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
import com.hmdp.utils.CacheClient;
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

    @Autowired
    private CacheClient cacheClient;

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
        //Shop shop = getShopWithLogicExpire(id);
        /**
         * 缓存穿透
         */
       /* Shop shop = cacheClient.querywithPassThrough(
                //注意函数式接口只是传递一个逻辑,逻辑的变量不一定要实参
                RedisConstants.CACHE_SHOP_KEY, id, Shop.class, this::getById,
                RedisConstants.CACHE_SHOP_TTL, TimeUnit.SECONDS);*/

        /**
         * 逻辑过期实现缓存击穿
         */
        /*Shop shop = cacheClient.querywithLogicExpire(RedisConstants.CACHE_SHOP_KEY, RedisConstants.LOCK_SHOP_KEY,
                id, Shop.class,this::getById, RedisConstants.CACHE_SHOP_TTL, TimeUnit.SECONDS);*/
        /**
         * 逻辑锁实现缓存击穿
         */
        Shop shop = cacheClient.querywithMutex(RedisConstants.CACHE_SHOP_KEY, RedisConstants.LOCK_SHOP_KEY, id,
                Shop.class, this::getById, RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);
        return Result.ok(shop);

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

}
