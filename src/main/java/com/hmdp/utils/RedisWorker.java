package com.hmdp.utils;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.text.DateFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

@Component
public class RedisWorker {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private static final long COUNT_BITS=32;

    public long createID(String cacheprefix){
        //1.生成时间戳
        LocalDateTime begin=LocalDateTime.of(2001,1,1,0,0,0);
        long beginSecond = begin.toEpochSecond(ZoneOffset.UTC);
        LocalDateTime now=LocalDateTime.now();
        long nowSecond = now.toEpochSecond(ZoneOffset.UTC);
        long timetamp=nowSecond-beginSecond;
        //2，生成计数器
        DateTimeFormatter timeFormatter= DateTimeFormatter.ofPattern("yyyy:MM:dd");
        String date= LocalDate.now().format(timeFormatter);
        Long counter = stringRedisTemplate.opsForValue().increment("cre:" + cacheprefix + ":" + date);
        //3.组合
        return timetamp<<COUNT_BITS | counter;
    }
}
