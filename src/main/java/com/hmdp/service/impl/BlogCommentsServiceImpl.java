package com.hmdp.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.BlogComments;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogCommentsMapper;
import com.hmdp.service.IBlogCommentsService;
import com.hmdp.service.IBlogService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class BlogCommentsServiceImpl extends ServiceImpl<BlogCommentsMapper, BlogComments> implements IBlogCommentsService {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private IUserService userService;

    @Autowired
    private IBlogService blogService;

    /**
     * 发表评论/回复
     * 只有两级：一级评论 parentId=0；回复的 parentId 统一指向一级评论，answerId 指向被回复的那条评论
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result saveComment(BlogComments comment) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("用户未登录");
        }
        if (comment == null || comment.getBlogId() == null || comment.getBlogId() <= 0) {
            return Result.fail("博客id无效");
        }
        if (StrUtil.isBlank(comment.getContent())) {
            return Result.fail("评论内容不能为空");
        }
        String content = comment.getContent().trim();
        if (content.length() > 255) {
            return Result.fail("评论内容不能超过255字");
        }
        if (blogService.getById(comment.getBlogId()) == null) {
            return Result.fail("博客不存在");
        }

        Long parentId = comment.getParentId() == null ? 0L : comment.getParentId();
        if (parentId < 0) {
            return Result.fail("父评论id无效");
        }
        if (parentId > 0) {
            BlogComments parent = getById(parentId);
            if (parent == null || !comment.getBlogId().equals(parent.getBlogId())) {
                return Result.fail("父评论不存在");
            }
            if (!Integer.valueOf(0).equals(parent.getStatus())) {
                return Result.fail("父评论不可回复");
            }
            Long answerId = parentId;
            // 回复的是二级评论时，归一到它的一级评论下，保证只有两级结构
            if (parent.getParentId() != null && parent.getParentId() > 0) {
                answerId = parent.getId();
                parentId = parent.getParentId();
            }
            comment.setParentId(parentId);
            comment.setAnswerId(answerId);
        } else {
            comment.setParentId(0L);
            comment.setAnswerId(0L);
        }

        // 这些字段由服务端决定，忽略客户端传值
        comment.setId(null);
        comment.setUserId(user.getId());
        comment.setContent(content);
        comment.setLiked(0);
        comment.setStatus(0);
        comment.setCreateTime(null);
        comment.setUpdateTime(null);
        save(comment);

        // 维护 tb_blog.comments 计数（历史数据可能为 null）
        blogService.update()
                .setSql("comments = IFNULL(comments, 0) + 1")
                .eq("id", comment.getBlogId())
                .update();

        return Result.ok(comment.getId());
    }

    /**
     * 分页查询一级评论，并组装每条评论的回复列表
     */
    @Override
    public Result queryCommentsByBlogId(Long blogId, Integer current) {
        if (blogId == null || blogId <= 0) {
            return Result.fail("博客id无效");
        }
        if (current == null || current < 1) {
            current = 1;
        }
        Page<BlogComments> page = new Page<>(current, SystemConstants.MAX_PAGE_SIZE);
        lambdaQuery()
                .eq(BlogComments::getBlogId, blogId)
                .eq(BlogComments::getParentId, 0L)
                .eq(BlogComments::getStatus, 0)
                .orderByDesc(BlogComments::getCreateTime)
                .page(page);
        List<BlogComments> roots = page.getRecords();
        if (roots.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }

        // 一次性查出本页所有一级评论的回复，避免逐条查询
        List<Long> rootIds = roots.stream().map(BlogComments::getId).collect(Collectors.toList());
        List<BlogComments> replies = lambdaQuery()
                .in(BlogComments::getParentId, rootIds)
                .eq(BlogComments::getStatus, 0)
                .orderByAsc(BlogComments::getCreateTime)
                .list();
        Map<Long, List<BlogComments>> replyMap = replies.stream()
                .collect(Collectors.groupingBy(BlogComments::getParentId));

        List<BlogComments> all = new ArrayList<>(roots);
        all.addAll(replies);
        fillUserInfo(all);

        for (BlogComments root : roots) {
            root.setReplies(replyMap.getOrDefault(root.getId(), Collections.emptyList()));
        }
        return Result.ok(roots);
    }

    /**
     * 评论点赞/取消点赞，点赞关系存 Redis ZSet，liked 计数存 MySQL
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result likeComment(Long id) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("用户未登录");
        }
        BlogComments comment = getById(id);
        if (comment == null || !Integer.valueOf(0).equals(comment.getStatus())) {
            return Result.fail("评论不存在");
        }

        String key = RedisConstants.BLOG_COMMENT_LIKED_KEY + id;
        String userId = user.getId().toString();
        Double score = stringRedisTemplate.opsForZSet().score(key, userId);
        boolean success;
        if (score != null) {
            // 取消点赞
            stringRedisTemplate.opsForZSet().remove(key, userId);
            success = update()
                    .setSql("liked = GREATEST(IFNULL(liked, 0) - 1, 0)")
                    .eq("id", id)
                    .update();
        } else {
            // 点赞
            stringRedisTemplate.opsForZSet().add(key, userId, System.currentTimeMillis());
            success = update()
                    .setSql("liked = IFNULL(liked, 0) + 1")
                    .eq("id", id)
                    .update();
        }
        return success ? Result.ok() : Result.fail("操作失败");
    }

    /**
     * 删除自己的评论：一级评论会连带删除其回复，并同步博客评论数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result deleteComment(Long id) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.fail("用户未登录");
        }
        BlogComments comment = getById(id);
        if (comment == null) {
            return Result.fail("评论不存在");
        }
        if (!user.getId().equals(comment.getUserId())) {
            return Result.fail("只能删除自己的评论");
        }

        List<BlogComments> replies = Collections.emptyList();
        if (comment.getParentId() != null && comment.getParentId() == 0L) {
            replies = lambdaQuery()
                    .eq(BlogComments::getParentId, id)
                    .list();
            if (!replies.isEmpty()) {
                removeByIds(replies.stream().map(BlogComments::getId).collect(Collectors.toList()));
            }
        }
        removeById(id);

        // 清理点赞关系
        List<String> likeKeys = new ArrayList<>();
        likeKeys.add(RedisConstants.BLOG_COMMENT_LIKED_KEY + id);
        replies.forEach(reply -> likeKeys.add(RedisConstants.BLOG_COMMENT_LIKED_KEY + reply.getId()));
        stringRedisTemplate.delete(likeKeys);

        // 同步博客评论数，不能减成负数
        if (comment.getBlogId() != null) {
            int removed = 1 + replies.size();
            blogService.update()
                    .setSql("comments = GREATEST(IFNULL(comments, 0) - " + removed + ", 0)")
                    .eq("id", comment.getBlogId())
                    .update();
        }
        return Result.ok();
    }

    /**
     * 批量填充评论人昵称、头像、当前用户点赞状态
     */
    private void fillUserInfo(List<BlogComments> comments) {
        if (comments.isEmpty()) {
            return;
        }
        Set<Long> userIds = comments.stream()
                .map(BlogComments::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, User> userMap = new HashMap<>();
        if (!userIds.isEmpty()) {
            userMap = userService.listByIds(userIds).stream()
                    .collect(Collectors.toMap(User::getId, user -> user));
        }
        for (BlogComments comment : comments) {
            User user = userMap.get(comment.getUserId());
            if (user != null) {
                comment.setName(user.getNickName());
                comment.setIcon(user.getIcon());
            }
            comment.setIsLike(isCommentLiked(comment.getId()));
        }
    }

    private boolean isCommentLiked(Long commentId) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return false;
        }
        Double score = stringRedisTemplate.opsForZSet()
                .score(RedisConstants.BLOG_COMMENT_LIKED_KEY + commentId, user.getId().toString());
        return score != null;
    }
}
