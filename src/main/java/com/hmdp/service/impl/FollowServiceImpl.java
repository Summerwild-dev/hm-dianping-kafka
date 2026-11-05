package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.injector.methods.Delete;
import com.baomidou.mybatisplus.core.injector.methods.DeleteById;
import com.baomidou.mybatisplus.extension.conditions.query.QueryChainWrapper;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Follow;
import com.hmdp.entity.User;
import com.hmdp.mapper.FollowMapper;
import com.hmdp.service.IFollowService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class FollowServiceImpl extends ServiceImpl<FollowMapper, Follow> implements IFollowService {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private IUserService userService;
    @Override
    public Result follow(Long id, boolean isfollow) {
        Long userId = UserHolder.getUser().getId();
        if (isfollow){

           //数据库中加入数据
           Follow follow=new Follow();
           follow.setFollowUserId(id);
           follow.setUserId(userId);
            boolean isSuccess = save(follow);
            if (!isSuccess){
                return Result.fail("关注失败");
            }
            //在redis存储关注列表
            stringRedisTemplate.opsForSet().add(RedisConstants.FOLLOW_KEY+userId,id.toString());
            return Result.ok();
        }
        //数据库中移除数据
        boolean isremove = remove(new QueryWrapper<Follow>()
                .eq("user_id", userId)
                .eq("follow_user_id", id));
        if (!isremove){
            return Result.fail("取关失败");
        }
        stringRedisTemplate.opsForSet().remove(RedisConstants.FOLLOW_KEY + userId, id.toString());
        return Result.ok();
    }

    /**
     * 判断是否关注
     * @param id
     * @return
     */
    @Override
    public Result isfollow(Long id) {
        Long userId = UserHolder.getUser().getId();
        //在redis里面查数据
        Boolean ismember = stringRedisTemplate.opsForSet().isMember(RedisConstants.FOLLOW_KEY + userId,
                id.toString());
        return Result.ok(ismember);
    }

    /**
     * 共同关注
     * @param id
     * @return
     */
    @Override
    public Result commonFollow(Long id) {
        Long userId = UserHolder.getUser().getId();
        Set<String> commons = stringRedisTemplate.opsForSet().intersect(RedisConstants.FOLLOW_KEY + id,
                RedisConstants.FOLLOW_KEY + userId);
        if (commons==null || commons.isEmpty()){
            return Result.ok(Collections.emptyList());
        }
        List<Long> ids = commons.stream().map(Long::valueOf).collect(Collectors.toList());
        List<User> users = userService.query().in("id", ids).list();
        //防止隐私泄露，转换成userdto
        List<UserDTO> userdtos = users.stream().map(user -> BeanUtil.copyProperties(user, UserDTO.class))
                .collect(Collectors.toList());
        return Result.ok(userdtos);
    }


}
