package com.hmdp.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.ShopType;
import com.hmdp.mapper.ShopTypeMapper;
import com.hmdp.service.IShopTypeService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisConstants;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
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
public class ShopTypeServiceImpl extends ServiceImpl<ShopTypeMapper, ShopType> implements IShopTypeService {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;


    /**
     * 展示所有商户类型
     * @return
     */
    @Override
    public Result shopTypeList() {

        List<ShopType> shopTypes=new ArrayList<>();
        //redis命中，直接返回

        //校验size
        Long size = stringRedisTemplate.opsForList().size(RedisConstants.CACHE_SHOPTYPE_KEY);

        if (size >0 && size != null){
            List<String> stringList=stringRedisTemplate.opsForList()
                    .range(RedisConstants.CACHE_SHOPTYPE_KEY,0,-1);
            for (String s : stringList) {
                ShopType type = JSONUtil.toBean(s, ShopType.class);
                shopTypes.add(type);
            }
            return Result.ok(shopTypes);
        }

        //redis未命中，查数据库
         shopTypes= query().orderByAsc("sort")
                                  .list();
        if (shopTypes !=null && ! shopTypes.isEmpty()){
            //把数据存入缓存区
            //每条数据单独转成jsonstr,再组合成集合，存储redis,如果一整集合直接转会出现jsonstr,会分不开的
            List<String> shoptypeStr=new ArrayList<>();
           shopTypes.forEach(shopType -> shoptypeStr.add(JSONUtil.toJsonStr(shopType)));
           stringRedisTemplate.opsForList().rightPushAll(RedisConstants.CACHE_SHOPTYPE_KEY,
                   shoptypeStr);
            return Result.ok(shopTypes);
        }
        //数据库没有，返回fail

        return Result.fail("无类型");
    }
}
