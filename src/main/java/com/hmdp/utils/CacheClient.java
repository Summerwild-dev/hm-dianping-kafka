package com.hmdp.utils;


import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.entity.Shop;
import io.lettuce.core.GeoArgs;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.KeyBoundCursor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

@Component
@Slf4j
public class CacheClient {

    //注解注入，也可以构造注入
    @Resource
    private StringRedisTemplate stringRedisTemplate;


    //定义一个线程池常量
    private static final ExecutorService CACHE_REBUILD_EXECUTOR= Executors.newFixedThreadPool(10);

    /**
     * 定义一个序列化对象到redis方法，可以设置过期时间
     */
    public void saveRedis(String key, Object o, long TTL, TimeUnit timeUnit){
         stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(o),TTL,timeUnit);
    }


    /**
     * 定义一个序列化对象到redis方法，可以设置逻辑过期时间
     */
    public void saveRedisWithLogicalExpire(String key,Object o,long logicalTTL,TimeUnit timeUnit){
        //每次序列化时就创建一个新对象
        RedisData<Object> redisData=new RedisData<>();
        redisData.setData(o);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(timeUnit.toSeconds(logicalTTL)));
        stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonStr(redisData));
    }

    /**
     * 利用缓存空值解决缓存穿透
     */
    public <R,ID> R querywithPassThrough(
            String keyprefix, ID id, Class<R> type, Function<ID,R> dbfallback,long ttl,TimeUnit timeUnit){
        //去缓存查,string类型存储会是json字符串
        String key=keyprefix+id;
        String s = stringRedisTemplate.opsForValue().get(key);
        //redis命中
        if (s !=null &&! s.isBlank()){
            R r = JSONUtil.toBean(s, type);
            //有则直接返回
            return r;
        }

        //是空值（空字符串）的情况
        if (s !=null ){
            System.out.println("空字符串分支");
            return null;
        }
        //未命中，去数据库查
        R r=dbfallback.apply(id);
        //数据库中有
        if (r != null){
            //存入到缓存中
            saveRedis(key,r,ttl,timeUnit);
            return r;
        }
        //再说一遍null不是空值，是找不到对象的意思,null统一打一个空标记
        System.out.println("null分支，打空标记");
        saveRedis(key,"",ttl,timeUnit);
        return null;
    }


    /**
     * 利用逻辑过期实现缓存击穿
     */
    public <R,ID> R querywithLogicExpire(
            String cacheprefix,String lockprefix,ID id,Class<R> type,Function<ID,R> dbfallback,
            long ttl,TimeUnit timeUnit){
        //1.去缓存查,string类型存储会是json字符串
        String cachekey=cacheprefix+id;
        String s = stringRedisTemplate.opsForValue().get(cachekey);
        //redis未命中，这个地方还是需要做校验，如果为空，直接返回null,这个strutil的isblank可以同时校验null,空串的情况
        if (StrUtil.isBlank(s)){
            return null;
        }

        //2.注逻辑过期其实是一直存在的，没有直接过期,泛型太鸡肋了，会被擦除
        RedisData logicData = JSONUtil.toBean(s, RedisData.class);
        JSONObject data = (JSONObject) logicData.getData();
        R r = JSONUtil.toBean(data, type);
        //2.所以查到逻辑未过期直接返回
        if (logicData.getExpireTime().isAfter(LocalDateTime.now())){
            System.out.println("数据未过期");
            return r;
        }
        //3.逻辑过期，抢锁不成功，返回旧数据
        System.out.println("数据过期");
        String lockkey=lockprefix+id;
        Boolean islock=trylock(lockkey);
        if (islock){
            // 双重校验：防止别的线程已经更新完缓存
            String ss = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
            if (StrUtil.isBlank(ss)){
                System.out.println("二次校验为空");
                deleteLock(lockkey);
                return null;
            }
            //再次校验是否过期
            logicData= JSONUtil.toBean(ss, RedisData.class);
            JSONObject data1 = (JSONObject) logicData.getData();
            r= JSONUtil.toBean(data1, type);
            if (logicData.getExpireTime().isAfter(LocalDateTime.now())) {
                // 已经更新好了，不用重建
                System.out.println("二次校验没有过期");
                deleteLock(lockkey);
                return r;
            }
            //抢到锁，并校验之后，创建新线程
            //这样可以保证就算返回旧数据也是最新旧数据
            CACHE_REBUILD_EXECUTOR.submit(() -> {
                try {
                    System.out.println("缓存重建");
                    R r1= dbfallback.apply(id);
                    this.saveRedisWithLogicalExpire(cachekey,r1,ttl,timeUnit);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    //由创建的异步任务来删锁

                    deleteLock(lockkey);
                    System.out.println("缓存创建完成，释放锁");
                }
            });
        }

        //5.未抢到锁，原来那个线程返回旧数据，最后两个一起返回商铺信息就可以
        return r;
    }

    /**
     * 利用互斥锁实现缓存击穿
     * @param lockprefix
     * @return
     */
    public <R,ID> R querywithMutex(String cacheprefix,String lockprefix,ID id,Class<R> type,
                                   Function<ID,R> dbfallback, long ttl,TimeUnit timeUnit){
        String cachekey=cacheprefix+id;
        //1.去缓存查,string类型存储会是json字符串
        String s = stringRedisTemplate.opsForValue().get(cachekey);
        //2.redis命中
        if (s !=null &&! s.isBlank()){
            R r = JSONUtil.toBean(s, type);
            //有则直接返回
            return r;
        }

        String lockkey=lockprefix+id;
        //标记一下是否抢到锁
        boolean lock=false;
        try {
            //3.未命中，然后抢锁不成功，休眠,醒后继续迭代
            lock = trylock(lockkey);
            if (! lock){
                Thread.sleep(50);
                return querywithMutex(cacheprefix,lockprefix,id,type,
                        dbfallback, ttl,timeUnit);
            }
            //4.抢锁成功，但是校验redis命中，直接返回
            s = stringRedisTemplate.opsForValue().get(cachekey);
            if (s !=null &&! s.isBlank()){
                R r= JSONUtil.toBean(s, type);
                //有则直接返回
                return r;
            }
            //5.抢锁成功，再次校验redis未命中
            //6.未命中，去数据库查
            R r = dbfallback.apply(id);
            Thread.sleep(200);
            //6.1数据库中有，直接返回,重建缓存
            if (r != null){
                //存入到缓存中
                saveRedis(cachekey,r,RedisConstants.CACHE_SHOP_TTL,TimeUnit.MINUTES);
                return r;
            }

            return null;
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            if (lock){
                deleteLock(lockkey);
            }
        }
    }

    /**
     * 抢锁
     * @param
     * @return
     */
    private boolean trylock(String key){
        Boolean lock = stringRedisTemplate.opsForValue()
                .setIfAbsent(key, "1");

        return lock;

    }

    /**
     * 释放锁
     * @param
     * @return
     */
    private void deleteLock(String key){
        stringRedisTemplate.delete(key);
    }
}
