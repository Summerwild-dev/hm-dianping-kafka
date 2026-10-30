package com.hmdp.service.impl;

import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisWorker;
import com.hmdp.utils.UserHolder;
import org.springframework.beans.factory.annotation.Autowired;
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


    /**
     * 抢秒杀卷
     * @param voucherId
     * @return
     */
    @Override
    @Transactional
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
        voucherOrder.setUserId(UserHolder.getUser().getId());
        voucherOrder.setCreateTime(LocalDateTime.now());
        save(voucherOrder);
        return Result.ok();
    }
}
