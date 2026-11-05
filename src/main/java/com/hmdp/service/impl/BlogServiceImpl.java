package com.hmdp.service.impl;

import cn.hutool.core.util.BooleanUtil;
import com.baomidou.mybatisplus.extension.conditions.query.QueryChainWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.entity.Blog;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.IBlogService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class BlogServiceImpl extends ServiceImpl<BlogMapper, Blog> implements IBlogService {

    @Autowired
    private IUserService userService;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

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
        Long userId = UserHolder.getUser().getId();
        Boolean islike = stringRedisTemplate.opsForSet().isMember(RedisConstants.BLOG_LIKED_KEY + blog.getId(),
               userId.toString());
        blog.setIsLike(BooleanUtil.isTrue(islike));
    }

    /**
     * 点赞功能，一直很疑惑点赞与否并未出现在数据库，怎么存储，实际上是存在redis中，查询是否存在该用户
     * @param id
     * @return
     */
    @Override
    public Result likeBlog(Long id) {
        Long userId = UserHolder.getUser().getId();
        //查询是否点赞
        Boolean islike = stringRedisTemplate.opsForSet().isMember(RedisConstants.BLOG_LIKED_KEY + id, userId.toString());
        if (Boolean.TRUE.equals(islike)) {
            //取消点赞
            //redis移除用户
            stringRedisTemplate.opsForSet().remove(RedisConstants.BLOG_LIKED_KEY + id, userId.toString());
            // 修改点赞数量
            boolean issuccess = update().setSql("liked = liked - 1").eq("id", id).update();
            if (!issuccess){
                return Result.fail("取消点赞失败");
            }
        } else {
            stringRedisTemplate.opsForSet().add(RedisConstants.BLOG_LIKED_KEY + id, userId.toString());
            // 修改点赞数量
            boolean issuccess = update().setSql("liked = liked + 1").eq("id", id).update();
            if (!issuccess){
                return Result.fail("点赞失败");
            }
        }
        return Result.ok();
    }

   

}
