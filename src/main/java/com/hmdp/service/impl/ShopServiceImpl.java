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
      //去缓存查,string类型存储会是json字符串
        String s = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
        //redis命中
        if (s!=null && ! s.isBlank()){
            Shop shop = JSONUtil.toBean(s, Shop.class);
            //有则直接返回
            return Result.ok(shop);
        }

        //未命中，去数据库查
        Shop shop = getById(id);
        //数据库中有
        if (shop != null){
            //存入到缓存中
            stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY + id,JSONUtil.toJsonStr(shop),
                    RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);
            return Result.ok(shop);
        }

        return Result.fail("该店铺不存在");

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
