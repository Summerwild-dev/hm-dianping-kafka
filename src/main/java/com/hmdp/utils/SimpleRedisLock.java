package com.hmdp.utils;

import cn.hutool.core.lang.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

//不要加component，不需要交给spring容器管理
public class SimpleRedisLock implements ILock{


    private StringRedisTemplate stringRedisTemplate;

    private String lockname;

    private static final String key_prefix="lock:";

    private static final String thread_prefix= UUID.randomUUID().toString(true)+"-";

    public SimpleRedisLock(StringRedisTemplate stringRedisTemplate, String lockname) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.lockname =lockname;
    }

    //定义一个脚本常量，启动只加载一次
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT;
    static {
         UNLOCK_SCRIPT=new DefaultRedisScript<>();
         UNLOCK_SCRIPT.setLocation(new ClassPathResource("unlock.lua"));
         UNLOCK_SCRIPT.setResultType(Long.class);
    }


   /* @Override
    public void unlock() {
        long threadId = Thread.currentThread().getId();
        String threadValue=thread_prefix+threadId;
        String s = stringRedisTemplate.opsForValue().get(key_prefix + lockname);
        if (threadValue.equals(s)){
            stringRedisTemplate.delete(key_prefix + lockname);
        }

    }*/

    //基于lua脚本释放锁，保证原子性
    @Override
    public void unlock() {
        stringRedisTemplate.execute(UNLOCK_SCRIPT, Collections.singletonList(key_prefix+lockname)
                                  ,thread_prefix+Thread.currentThread().getId());
    }


    @Override
    //要区分不同进程，还有是否同一用户
    public boolean trylock(long timeoutsec) {
        //加上线程标识，最后是某一个线程抢到锁
        long threadId = Thread.currentThread().getId();
        Boolean success = stringRedisTemplate.opsForValue()
                //识别不同类别的不同用户的锁，一个用户只能抢一把
                .setIfAbsent(key_prefix + lockname, thread_prefix+threadId,
                        timeoutsec, TimeUnit.SECONDS);
        return Boolean.TRUE.equals(success);
    }
}