package com.hmdp.Interceptor;


import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import com.hmdp.dto.UserDTO;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.lang.Nullable;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.concurrent.TimeUnit;


public class RfreshInterceptor implements HandlerInterceptor {

    //没有属性，需要配置文件配置才可以有属性
    private StringRedisTemplate stringRedisTemplate;

    public RfreshInterceptor(StringRedisTemplate stringRedisTemplate){
           this.stringRedisTemplate=stringRedisTemplate;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        /*HttpSession session = request.getSession();
        //登录成功会把user设置到session,在登录那个地方的设置
        UserDTO user = (UserDTO) session.getAttribute("user");
        if (user == null) {
            response.setStatus(401);
            return false;
        }
        //保存用户到threadlocal，用来存储信息
        UserHolder.saveUser(user);
        return true;*/

        String token = request.getHeader("authorization");
        if (token==null){
            return true;
        }

        Map<Object, Object> entries = stringRedisTemplate.opsForHash().entries(RedisConstants.LOGIN_USER_KEY+token);
        //获得对象
        System.out.println("redis拿到的entries：" + entries);
        UserDTO userDTO=new UserDTO();
        BeanUtil.fillBeanWithMap(entries,userDTO, CopyOptions.create().setIgnoreNullValue(true));

        //刷新拦截器直接放行就可以
        if (userDTO == null) {

            return true;
        }


        //保存用户到threadlocal，用来存储信息
        UserHolder.saveUser(userDTO);
        //只要用户一直在发起请求，更新token的有效期,那个key注意一定是token加前缀
        stringRedisTemplate.expire(RedisConstants.LOGIN_USER_KEY+token,30, TimeUnit.MINUTES);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, @Nullable Exception ex) throws Exception {
        //一次请求完成，移除用户信息
        UserHolder.removeUser();

    }
}
