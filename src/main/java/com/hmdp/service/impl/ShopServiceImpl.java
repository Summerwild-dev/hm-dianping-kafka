package com.hmdp.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSON;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RedisData;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;

import static org.springframework.data.redis.domain.geo.GeoReference.fromCoordinate;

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

    @Autowired
    private IShopService shopService;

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
         * 互斥锁实现缓存击穿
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

    /**
     * 查询商铺
     * @param typeId
     * @param current
     * @param x
     * @param y
     * @return
     */
    @Override
    public Result queryShopByType(Integer typeId, Integer current, Double x, Double y) {
        //1.先判断是否有坐标存在
        if (x==null || y==null){
            // 根据类型分页查询
            Page<Shop> page = shopService.query()
                    .eq("type_id", typeId)
                    .page(new Page<>(current, SystemConstants.DEFAULT_PAGE_SIZE));
            // 返回数据
            return Result.ok(page.getRecords());
        }
        //有坐标存在，计算距离要基于redis，所以只能手动分页
        //计算分页参数
        int from=(current-1)*SystemConstants.DEFAULT_PAGE_SIZE;
        int end=current*SystemConstants.DEFAULT_PAGE_SIZE;

        //搜索到指定半径内的商户
        String key=RedisConstants.SHOP_GEO_KEY+typeId;
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = stringRedisTemplate.opsForGeo().search(
                key,
                fromCoordinate(x, y),
                new Distance(5000),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs()
                        .includeDistance()
                        .limit(end)
        );
        //解析结果里的商户
        if (results==null){
            return Result.ok("附近无商户");
        }
        List<GeoResult<RedisGeoCommands.GeoLocation<String>>> contents = results.getContent();
        //用流操作,不用去收集，我们已经自动定义了list和map
        List<Long> ids=new ArrayList<>();
        //接收distance
        Map<Long,Distance> distanceMap=new HashMap<>();
        contents.stream().skip(from).forEach(georesult->{
            Long id=Long.valueOf( georesult.getContent().getName());
            ids.add(id);
            Distance distance = georesult.getDistance();
            distanceMap.put(id,distance);
        });
        //加一个非空校验，可能会跳过完
        if (ids.isEmpty()){
            return Result.ok(Collections.emptyList());
        }

        //查询商铺信息
        String idstr=StrUtil.join(",",ids);
        List<Shop> shops = shopService.query().in("id", ids)
                .last("order by field (id," + idstr + ")").list();
        //自动装箱
        for (Shop shop : shops) {
            Long id = shop.getId();
            shop.setDistance(distanceMap.get(id).getValue());
        }

        return Result.ok(shops);

    }

    /**
     * 记录用户访问，统计UV
     */
    @Override
    public Result incrementShopUv(Long id) {
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            return Result.ok();
        }
        stringRedisTemplate.opsForHyperLogLog().add(RedisConstants.SHOP_UV_KEY + id, user.getId().toString());
        return Result.ok();
    }

    /**
     * 查询店铺UV
     */
    @Override
    public Result queryShopUv(Long id) {
        Long uv = stringRedisTemplate.opsForHyperLogLog().size(RedisConstants.SHOP_UV_KEY + id);
        return Result.ok(uv);
    }


    /**
     * 抢锁
     * @param
     * @return
     */
    private boolean trylock(String key){
        Boolean lock = stringRedisTemplate.opsForValue()
                .setIfAbsent(key, "1");

        return Boolean.TRUE.equals(lock);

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
