package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.conditions.query.QueryChainWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.dto.ScrollResult;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.entity.Follow;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.IBlogService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IFollowService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static net.sf.jsqlparser.util.validation.metadata.NamedObject.user;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Slf4j
@Service
public class BlogServiceImpl extends ServiceImpl<BlogMapper, Blog> implements IBlogService {

    @Autowired
    private IUserService userService;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private IFollowService followService;

    @Override
    public Result queryHotBlog(Integer current) {
        // 根据用户查询
        Page<Blog> page = query()
                .orderByDesc("liked")
                .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));
        // 获取当前页数据
        List<Blog> records = page.getRecords();
        records.forEach(blog -> {
            getUserInfo(blog);
            isBlogLiked(blog);
        });
        return Result.ok(records);

    }


    //查询用户信息
    private void getUserInfo(Blog blog) {
        // 查询用户

        Long userId = blog.getUserId();
        User user = userService.getById(userId);
        blog.setName(user.getNickName());
        blog.setIcon(user.getIcon());
    }

    //根据id查询博客，也就是先查博客，再根据博客的userid查用户
    @Override
    public Result queryBlog(Long id) {
        //转成集合
        List<Blog> blogs = query().eq("id", id)
                .list();
        if (blogs == null || blogs.isEmpty()) {
            return Result.fail("博客不存在");
        }
        Blog blog = blogs.get(0);
        getUserInfo(blog);
        isBlogLiked(blog);
        return Result.ok(blog);
    }

    /**
     * 是否点过赞
     * @param blog
     */
    private void isBlogLiked(Blog blog) {
        //判断当前用户是否点过赞
        UserDTO user = UserHolder.getUser();
        if (user==null){
            log.info("用户未登录");
            return;
        }
        Long userId = user.getId();
        Double score = stringRedisTemplate.opsForZSet().score(RedisConstants.BLOG_LIKED_KEY + blog.getId(),
               userId.toString());
        if (score == null){
            blog.setIsLike(Boolean.FALSE);

        }else {
            blog.setIsLike(Boolean.TRUE);
        }


    }

    /**
     * 点赞功能，一直很疑惑点赞与否并未出现在数据库，怎么存储，实际上是存在redis中，查询是否存在该用户
     * @param id
     * @return
     */
    @Override
    public Result likeBlog(Long id) {
        //判断当前用户是否点过赞
        UserDTO user = UserHolder.getUser();
        if (user==null){
            log.info("用户未登录");
            return Result.fail("用户未登录");
        }
        Long userId = user.getId();
        //查询是否点赞->查询分数
        Double score = stringRedisTemplate.opsForZSet().score(RedisConstants.BLOG_LIKED_KEY + id, userId.toString());
        if (score!=null) {
            //取消点赞
            //redis移除用户
            stringRedisTemplate.opsForZSet().remove(RedisConstants.BLOG_LIKED_KEY + id, userId.toString());
            // 修改点赞数量
            boolean issuccess = update().setSql("liked = liked - 1").eq("id", id).update();
            if (!issuccess){
                return Result.fail("取消点赞失败");
            }
        } else {
            stringRedisTemplate.opsForZSet().add(RedisConstants.BLOG_LIKED_KEY + id, userId.toString(),
                    System.currentTimeMillis());
            // 修改点赞数量
            boolean issuccess = update().setSql("liked = liked + 1").eq("id", id).update();
            if (!issuccess){
                return Result.fail("点赞失败");
            }
        }
        return Result.ok();
    }

    /**
     * 点赞排行榜
     * @param id
     * @return
     */
    @Override
    public Result blogLikes(Long id) {
        //根据博客id在redis里查点赞用户
        // redis zset range 返回的Set是LinkedHashSet，有序
        Set<String> userIds = stringRedisTemplate.opsForZSet()
                .range(RedisConstants.BLOG_LIKED_KEY + id, 0, 4);
        if (userIds.isEmpty()){
            return Result.ok();
        }
        //转换成整型包装类
        List<Long> ids = userIds.stream().map(Long::valueOf)
                .collect(Collectors.toList());
        String idsStr = StrUtil.join(",", ids);
        //根据用户id查用户信息
        List<User> users = userService.query().in("id", ids)
                .last("ORDER BY FIELD (id," + idsStr + ")").list();
        //返回userdto
        List<UserDTO> userDtos = users.stream().map(user -> BeanUtil.copyProperties(user, UserDTO.class))
                .collect(Collectors.toList());
        return Result.ok(userDtos);
    }

    /**
     * 保存博客并发送
     * @param blog
     * @return
     */
    @Override
    public Result saveBlogs(Blog blog) {
        // 获取登录用户
        UserDTO user = UserHolder.getUser();
        if (user==null){
            return Result.fail("用户未登录");
        }
        Long userId = user.getId();
        blog.setUserId(user.getId());
        // 保存探店博文
         save(blog);
        Long blogId = blog.getId();
        //发送到粉丝收件箱
        //1.查询粉丝id
        List<Follow> followers = followService.query().eq("follow_user_id", userId).list();
        if (followers==null || followers.isEmpty()){
            return Result.ok(blogId);
        }
        //2.发送到收件箱
        for (Follow follower : followers) {
            stringRedisTemplate.opsForZSet().add(RedisConstants.FOLLOW_BLOG_KEY+follower.getUserId()
                    ,blogId.toString(),System.currentTimeMillis());
        }
        // 返回id
        return Result.ok(blogId);
    }

    /**
     * 推送blog，滚动分页查询，采用的是推模式，所以直接去收件箱拉取就可以
     * @param offset
     * @param lastId
     * @return
     */
    @Override
    public Result pushBlog(Integer offset, Long lastId) {
        if (UserHolder.getUser()==null){
            return Result.fail("用户未登录");
        }
        Long userId = UserHolder.getUser().getId();
        Set<ZSetOperations.TypedTuple<String>> typedTuples = stringRedisTemplate.opsForZSet().reverseRangeByScoreWithScores(
                RedisConstants.FOLLOW_BLOG_KEY + userId, 0.0, lastId.doubleValue(), offset, 3
        );
        if (typedTuples==null||typedTuples.isEmpty()){
            return Result.ok();
        }
        Integer os=1;
        Double mintime=lastId.doubleValue();
        List<String> Idsl=new ArrayList<>(typedTuples.size());
        //记录最小时间戳和相同个数
        for (ZSetOperations.TypedTuple<String> typedTuple : typedTuples) {
            //反正遍历到最后，就是新的最小时间戳
            Double time=typedTuple.getScore();
            if (time == mintime){
                os++;
            }else {
                os=1;
            }
            Idsl.add(typedTuple.getValue());
            mintime= time;
        }
        //查询博客和用户信息
        List<Long> blogIds = Idsl.stream().map(Long::valueOf).collect(Collectors.toList());
        String idstr = StrUtil.join(",", blogIds);
        List<Blog> blogs = query().in("id", blogIds)
                .last("order by field (id," + idstr + ")").list();
        for (Blog blog : blogs) {
            Long userId1 = blog.getUserId();
            User user = userService.getById(userId1);
            blog.setIcon(user.getIcon());
            blog.setName(user.getNickName());
            isBlogLiked(blog);
        }
        //封装结果
        ScrollResult scrollResult=new ScrollResult();
        scrollResult.setList(blogs);
        scrollResult.setMinTime(mintime.longValue());
        scrollResult.setOffset(os);
        return Result.ok(scrollResult);
    }


}
