package com.hmdp.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSON;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RedisData;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    //定义一个线程池常量
    private static final ExecutorService CACHE_REBUILD_EXECUTOR= Executors.newFixedThreadPool(10);
    /**
     * 查询商铺信息
     * @param id
     * @return
     */
    @Override
    public Result getShopById(Long id) {

        /**
         * 缓存穿透
         */
        //Shop shop = getShopByIdwithCachePenetration(id);

        /**
         * 互斥锁缓存击穿
         */
        //Shop shop=getShopByIdwithCacheBreakdown(id);

        /**
         * 逻辑过期实现缓存击穿
         */
        Shop shop = getShopWithLogicExpire(id);
        return Result.ok(shop);

    }

    /**
     * 逻辑过期实现缓存击穿
     * @return
     */
    private Shop getShopWithLogicExpire(Long id){
        //1.去缓存查,string类型存储会是json字符串
        String s = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
        //redis未命中，这个地方还是需要做校验，如果为空，直接返回null,这个strutil的isblank可以同时校验null,空串的情况
        if (StrUtil.isBlank(s)){
            return null;
        }

        //2.注逻辑过期其实是一直存在的，没有直接过期,泛型太鸡肋了，会被擦除
        RedisData logicShop = JSONUtil.toBean(s, RedisData.class);
        JSONObject data = (JSONObject) logicShop.getData();
        Shop shop = JSONUtil.toBean(data, Shop.class);
        //2.所以查到逻辑未过期直接返回
        if (logicShop.getExpireTime().isAfter(LocalDateTime.now())){
            System.out.println("数据未过期");
            return shop;
        }
        //3.逻辑过期，抢锁不成功，返回旧数据
        System.out.println("数据过期");
        String key=RedisConstants.LOCK_SHOP_KEY+id;
        Boolean islock=trylock(key);
        if (islock){
            // 双重校验：防止别的线程已经更新完缓存
            String ss = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
            if (StrUtil.isBlank(ss)){
                System.out.println("二次校验为空");
                deleteLock(key);
                return null;
            }
            RedisData logicShop1 = JSONUtil.toBean(ss, RedisData.class);
            JSONObject data1 = (JSONObject) logicShop1.getData();
            Shop shop1 = JSONUtil.toBean(data1, Shop.class);
            if (logicShop1.getExpireTime().isAfter(LocalDateTime.now())) {
                // 已经更新好了，不用重建
                System.out.println("二次校验没有过期");
                deleteLock(key);
                return shop1;
            }
            //抢到锁，并校验之后，创建新线程
            CACHE_REBUILD_EXECUTOR.submit(() -> {
                try {
                    System.out.println("缓存重建");
                    this.saveShopRedis(id,30L);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                } finally {
                    //由创建的异步任务来删锁

                    deleteLock(key);
                    System.out.println("缓存创建完成，释放锁");
                }
            });
            }

        //5.未抢到锁，原来那个线程返回旧数据，最后两个一起返回商铺信息就可以
        return shop;
    }

    /**
     * 互斥锁缓存击穿
     * @param id
     * @return
     */
    private Shop getShopByIdwithCacheBreakdown(long id){
        //1.去缓存查,string类型存储会是json字符串
        String s = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
        //2.redis命中
        if (s !=null &&! s.isBlank()){
            Shop shop = JSONUtil.toBean(s, Shop.class);
            //有则直接返回
            return shop;
        }

        String key=RedisConstants.LOCK_SHOP_KEY+id;
        //标记一下是否抢到锁
        boolean lock=false;
        try {
            //3.未命中，然后抢锁不成功，休眠,醒后继续迭代
            lock = trylock(key);
            if (! lock){
                Thread.sleep(50);
                return getShopByIdwithCacheBreakdown(id);
            }
            //4.抢锁成功，但是校验redis命中，直接返回
            s = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
            if (s !=null &&! s.isBlank()){
                Shop shop = JSONUtil.toBean(s, Shop.class);
                //有则直接返回
                return shop;
            }
            //5.抢锁成功，再次校验redis未命中
            //6.未命中，去数据库查
            Shop shop = getById(id);
            Thread.sleep(200);
            //6.1数据库中有，直接返回,重建缓存
            if (shop != null){
                //存入到缓存中
                stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY + id,JSONUtil.toJsonStr(shop),
                        RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);
                return shop;
            }

            return null;
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            if (lock){
                deleteLock(key);
            }
        }

    }

    /**
     * 缓存穿透情况，不存在的值
     * @param id
     * @return
     */
    private Shop getShopByIdwithCachePenetration(long id){
        //去缓存查,string类型存储会是json字符串
        String s = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
        //redis命中
        if (s !=null &&! s.isBlank()){
            Shop shop = JSONUtil.toBean(s, Shop.class);
            //有则直接返回
            return shop;
        }

        //是空值（空字符串）的情况
        if (s !=null ){
            System.out.println("空字符串分支");
            return null;
        }
        //未命中，去数据库查
        Shop shop = getById(id);
        //数据库中有
        if (shop != null){
            //存入到缓存中
            stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY + id,JSONUtil.toJsonStr(shop),
                    RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);
            return shop;
        }
        //再说一遍null不是空值，是找不到对象的意思,null统一打一个空标记
        System.out.println("null分支，打空标记");
        stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY+id,""
                ,RedisConstants.CACHE_NULL_TTL,TimeUnit.MINUTES);

        return null;
    }

    /**
     * 更新店铺信息
     * @param shop
     * @return
     */
    @Override
    public Result updateshopById(Shop shop) {

        if (shop.getId()==null){
            return Result.fail("店铺id不能为空");
        }
       //先更新数据库
        shop.setUpdateTime(LocalDateTime.now());
        updateById(shop);
       //再删除缓存
       stringRedisTemplate.delete(RedisConstants.CACHE_SHOP_KEY + shop.getId());
       return Result.ok();
    }

    /**
     * 从数据库把商铺信息重建缓存中
     * @param id
     * @param expire
     */
    public void saveShopRedis(Long id,Long expire) throws InterruptedException {
        Shop shop = getById(id);
        //Thread.sleep(200);
        //模拟实际查询数据库的时间
        RedisData<Shop> redisData=new RedisData<>();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(expire));
        //重建缓存，set在key存在时，相当于修改了
        stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY+id,JSONUtil.toJsonStr(redisData));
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
