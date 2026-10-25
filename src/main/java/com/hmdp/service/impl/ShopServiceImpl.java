package com.hmdp.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSON;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisConstants;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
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
         * 缓存击穿
         */

        Shop shop=getShopByIdwithCacheBreakdown(id);
        return Result.ok(shop);

    }

    /**
     * 缓存击穿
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

        //标记一下是否抢到锁
        boolean lock=false;
        try {
            //3.未命中，然后抢锁不成功，休眠,醒后继续迭代
            lock = trylock(id);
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
                deleteLock(id);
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
     * 抢商品锁
     * @param id
     * @return
     */
    private boolean trylock(long id){
        Boolean lock = stringRedisTemplate.opsForValue()
                .setIfAbsent(RedisConstants.LOCK_SHOP_KEY + id, "1");

        return lock;

    }

    /**
     * 释放商品锁
     * @param id
     * @return
     */
    private void deleteLock(long id){
        stringRedisTemplate.delete(RedisConstants.LOCK_SHOP_KEY + id);
    }
}
