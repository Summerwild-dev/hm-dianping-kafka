package com.hmdp.service;

import com.hmdp.dto.Result;
import com.hmdp.entity.BlogComments;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface IBlogCommentsService extends IService<BlogComments> {

    /**
     * 发表评论/回复
     */
    Result saveComment(BlogComments comment);

    /**
     * 分页查询博客下的一级评论，每条一级评论带上它的回复列表
     */
    Result queryCommentsByBlogId(Long blogId, Integer current);

    /**
     * 评论点赞/取消点赞
     */
    Result likeComment(Long id);

    /**
     * 删除自己的评论（一级评论会连带删除其回复）
     */
    Result deleteComment(Long id);
}
