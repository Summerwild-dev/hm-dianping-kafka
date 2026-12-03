package com.hmdp.config;


import com.hmdp.Interceptor.LoginInterceptor;
import com.hmdp.Interceptor.RfreshInterceptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.annotation.Resource;

@Configuration
@Slf4j
public class MvcConfig implements WebMvcConfigurer {

    @Resource
    private final StringRedisTemplate stringRedisTemplate;


    //有参构造器
    public MvcConfig(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }


    /**
     * 配置拦截器
     * @param registry
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        log.info("配置拦截器.....");
        registry.addInterceptor(new LoginInterceptor())
                .excludePathPatterns("/user/code","/user/login","/shop/**","/shop-type/list","/blog/**", "/kafka/send")
                .order(1);

        log.info("配置刷新拦截器");
        registry.addInterceptor(new RfreshInterceptor(stringRedisTemplate)).order(0);
    }
}
