package com.hmdp.service.impl;

import com.baomidou.mybatisplus.extension.conditions.query.QueryChainWrapper;
import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.ILock;
import com.hmdp.utils.RedisWorker;
import com.hmdp.utils.SimpleRedisLock;
import com.hmdp.utils.UserHolder;
import org.springframework.aop.framework.AopContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder> implements IVoucherOrderService {


    @Autowired
    private ISeckillVoucherService iSeckillVoucherService;
    @Autowired
    private RedisWorker redisWorker;
    //不要自己new,spring管理
    @Autowired
    private StringRedisTemplate stringRedisTemplate;



    /**
     * 抢秒杀卷
     * @param voucherId
     * @return
     */
    @Override
    //再这个地方加事务，会导致锁释放之后才提交事务，一定要先提交事务再释放锁
    public Result killVoucher(Long voucherId) {

        //通过id查是否有
        SeckillVoucher seckill = iSeckillVoucherService.getById(voucherId);

        if (seckill==null){
            return Result.fail("该优惠卷不存在");
        }
        //校验时间
        if (seckill.getBeginTime().isAfter(LocalDateTime.now())){
            return Result.fail("优惠卷未生效");
        }
        if (seckill.getEndTime().isBefore(LocalDateTime.now())){
            return Result.fail("优惠卷已过期");
        }
        Integer stock = seckill.getStock();
        //校验库存
        if (seckill.getStock()<=0){
            return Result.fail("优惠卷库存不足");
        }

        //校验同一用户只能下一单,查数量，这个地方有查询，有更新还是会存在线程安全问题，可以加锁，一个用户获得自己的锁
       /* Long userid = UserHolder.getUser().getId();
        //字符串是不可变型，每次tostring会创建一个新的对象，用intern可以在常量池找到同一个
        synchronized (userid.toString().intern()){
            //锁一定加在事务之前，保证事务提交之后再释放锁
            //事务只有基于代理对象才生效，直接this调用会导致事务失效，所以获取代理对象
            // (类型和实现类的接口一致，这也是为什么可以构造注入)，
            // 其实也可以构造注入
            //注意设置暴露代理对象
            IVoucherOrderService proxy = (IVoucherOrderService) AopContext.currentProxy();
            proxy.createVoucherid(voucherId);
        }*/

        //不同进程不同线程的分布式锁
        Long userid = UserHolder.getUser().getId();
        SimpleRedisLock simpleRedisLock=new SimpleRedisLock(stringRedisTemplate,"order:"+userid);
        boolean islock = simpleRedisLock.trylock(1200);
        if (!islock){
            return Result.fail("该用户不能重复下单");
        }
        //抢到锁之后
        try {
            IVoucherOrderService proxy = (IVoucherOrderService) AopContext.currentProxy();
            return proxy.createVoucherid(voucherId);
        } finally {
            simpleRedisLock.unlock();
        }
    }

    /** return
     * 一个用户下一单
     * @param voucherId
     * @return
     */
    @Transactional
    @Override
    public  Result createVoucherid(Long voucherId){
        //校验同一用户只能下一单,查数量，这个地方有查询，有更新还是会存在线程安全问题，可以加锁，一个用户获得自己的锁
        Long userid = UserHolder.getUser().getId();
        Integer count = query().eq("voucher_id", voucherId)
                .eq("user_id", userid).count();
        if (count>0){
            return Result.fail("该用户不能重复下单");
        }
        //库存减1
        boolean success = iSeckillVoucherService.update()
                .eq("voucher_id", voucherId)
                .gt("stock", 0)
                //数据库自行减一
                .setSql("stock=stock-1")
                .update();
        if (!success){
            return Result.fail("秒杀失败");
        }
        //生成优惠卷订单
        VoucherOrder voucherOrder=new VoucherOrder();
        long voucherorderId = redisWorker.createID("seckill");
        voucherOrder.setId(voucherorderId);
        voucherOrder.setVoucherId(voucherId);
        voucherOrder.setUserId(userid);
        voucherOrder.setCreateTime(LocalDateTime.now());
        save(voucherOrder);
        return Result.ok();
    }
}
