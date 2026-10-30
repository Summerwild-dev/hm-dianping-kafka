package com.hmdp.utils;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

//不要加component，不需要交给spring容器管理
public class SimpleRedisLock implements ILock{


    private StringRedisTemplate stringRedisTemplate;

    private String lockname;

    private static final String key_prefix="lock:";

    public SimpleRedisLock(StringRedisTemplate stringRedisTemplate, String lockname) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.lockname =lockname;
    }


    @Override
    public void unlock() {
         stringRedisTemplate.delete(key_prefix + lockname);
    }

    @Override
    //要区分不同进程，还有是否同一用户
    public boolean trylock(long timeoutsec) {
        //加上线程标识，最后是某一个线程抢到锁
        long threadId = Thread.currentThread().getId();
        Long userId = UserHolder.getUser().getId();
        Boolean success = stringRedisTemplate.opsForValue()
                //识别不同类别的不同用户的锁，一个用户只能抢一把
                .setIfAbsent(key_prefix + lockname+":"+userId, String.valueOf(threadId),
                timeoutsec, TimeUnit.SECONDS);
        return Boolean.TRUE.equals(success);
    }
}
