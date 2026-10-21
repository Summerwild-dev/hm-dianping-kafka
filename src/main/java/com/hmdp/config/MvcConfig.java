package com.hmdp.config;


import com.hmdp.Interceptor.LoginInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

@Configuration
public class MvcConfig {

    //配置拦截器
    public void addInterceptors(InterceptorRegistry registry){
        //所有登录路径下的请求都不拦截
        registry.addInterceptor(new LoginInterceptor())
                .excludePathPatterns("/user/code","/user/login");
    }
}
