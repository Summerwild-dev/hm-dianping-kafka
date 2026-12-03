package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.extension.conditions.query.QueryChainWrapper;
import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.kafka.KafkaConsumer;
import com.hmdp.kafka.KafkaProducer;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.*;
import io.netty.util.concurrent.SingleThreadEventExecutor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.ibatis.javassist.bytecode.analysis.Util;
import org.springframework.aop.framework.AopContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.PostConstruct;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;


/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Slf4j
@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder> implements IVoucherOrderService {


    @Autowired
    private ISeckillVoucherService iSeckillVoucherService;
    @Autowired
    private RedisWorker redisWorker;

    //不要自己new,spring管理
    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    // 注入自身代理，用于让 @Transactional 生效（同类自调用会绕过 Spring AOP）,stream
   /* @Autowired
    @Lazy
    private VoucherOrderServiceImpl self;*/

    private static final String streamKey="stream.orders";

    private static final String pendingKey=RedisConstants.SECKILL_PENDING_KEY;

    @Autowired
    private KafkaProducer kafkaProducer;


    //加入秒杀资格lua脚本
    private static final DefaultRedisScript<Long> sekillQualify;
    static {
        //不要忘记new对象
        sekillQualify=new DefaultRedisScript<>();
        sekillQualify.setLocation(new ClassPathResource("seckill_qualify.lua"));
        sekillQualify.setResultType(Long.class);
    }

    //定义阻塞队列
    //private BlockingQueue<VoucherOrder> orderTasks=new ArrayBlockingQueue<>(1024*1024);
    //定义线程池,这个线程池主要用于提交异步线程任务，stream
    //private static final ExecutorService SEKILL_ORDER_EXECUTOR=Executors.newSingleThreadExecutor();


    //定义一个优惠卷订单处理器,其实就是定义任务类,stream
   /* private class VoucherOrderHandler implements Runnable{
        @Override
        public void run() {
            while (true){
                try {
                    List<MapRecord<String, Object, Object>> list = stringRedisTemplate.opsForStream().read(Consumer.from("g1", "c1"),
                            StreamReadOptions.empty().count(1).block(Duration.ofSeconds(2)),
                            StreamOffset.create(streamKey, ReadOffset.lastConsumed()));
                    if (list==null || list.isEmpty()){
                        //结束本次循环，开始下一次循环
                        continue;
                    }
                    //这里的string是消息的编号
                    for (MapRecord<String, Object, Object> entries : list) {
                        VoucherOrder voucherOrder = BeanUtil.fillBeanWithMap(entries.getValue(), new VoucherOrder(), true);

                        self.handleVoucherOrder(voucherOrder);
                        //处理完打一下标志
                        stringRedisTemplate.opsForStream().acknowledge(streamKey, "g1", entries.getId());
                    }
                } catch (Exception e) {
                    log.error("订单处理失败", e);
                    try {
                        handlePendingList();
                    } catch (InterruptedException ex) {
                        throw new RuntimeException(ex);
                    }
                }
                }
            }
        }
*/

    //处理异常消息,stream
    /*private void handlePendingList() throws InterruptedException {
        while (true) {
            try {
                //读取待确认消息
                List<MapRecord<String, Object, Object>> list = stringRedisTemplate.opsForStream().read(Consumer.from("g1", "c1"),
                        StreamReadOptions.empty().count(1).block(Duration.ofSeconds(2)),
                        StreamOffset.create(streamKey, ReadOffset.from("0")));
                if (list==null || list.isEmpty()){
                  break;
                }
                //这里的string是消息的编号
                for (MapRecord<String, Object, Object> entries : list) {
                    VoucherOrder voucherOrder = BeanUtil.fillBeanWithMap(entries.getValue(), new VoucherOrder(), true);

                    self.handleVoucherOrder(voucherOrder);
                    //处理完打一下标志
                    stringRedisTemplate.opsForStream().acknowledge(streamKey, "g1", entries.getId());
                    }

            } catch (Exception e) {
                 log.error("处理pending-list异常", e);
                 Thread.sleep(20);
            }
        }
    }*/

    // 项目Bean初始化完成，自动启动线程,stream
    /*@PostConstruct
    public void initHandler() {
       SEKILL_ORDER_EXECUTOR.submit(new VoucherOrderHandler());
    }
*/
    @Transactional
    //处理订单
    public void handleVoucherOrder(VoucherOrder order) {

        //校验同一用户只能下一单
        Long userid = order.getUserId();
        Integer count = query().eq("voucher_id", order.getVoucherId())
                .eq("user_id", userid).count();
        if (count>0){
            log.info("重复购买");
            return;
        }
        //库存减1
        boolean success = iSeckillVoucherService.update()
                .eq("voucher_id", order.getVoucherId())
                .gt("stock", 0)
                //数据库自行减一
                .setSql("stock=stock-1")
                .update();


        /* if (!success){
            log.info("秒杀失败");
            return;
        }*/


        //kafka
        if (!success) {
            throw new IllegalStateException("数据库库存扣减失败");
        }

        save(order);
    }

    /**
     * 抢秒杀卷(秒杀优化)
     * @param voucherId
     * @return
     */
    @Override
    public Result killVoucher(Long voucherId) {
        //调用lua脚本判断是否有秒杀资格
        String stckKey=RedisConstants.SECKILL_STOCK_KEY+voucherId;
        String orderKey=RedisConstants.SECKILL_ORDER_KEY+voucherId;

        Long userId = UserHolder.getUser().getId();
        long voucherorderId = redisWorker.createID("seckill");


        // 构造订单,kafka生产需要
        VoucherOrder order = new VoucherOrder();
        order.setId(voucherorderId);
        order.setUserId(userId);
        order.setVoucherId(voucherId);
        String orderJson = JSONUtil.toJsonStr(order);

        //调用list工具类,调用lua脚本保证原子性,构造订单需要在lua脚本之前，lua脚本会存储pending订单消息
        Long flag = stringRedisTemplate.execute(sekillQualify, List.of(stckKey, orderKey,pendingKey),
                userId.toString(), StrUtil.toString(voucherorderId),orderJson);

        if (flag == null) {
            return Result.fail("秒杀异常");
        }

        if (flag==1){
            return Result.fail("库存不足");
        }

        if (flag==2){
            log.info("进入该分支：");
            return Result.fail("该用户不能重复下单");
        }
        //阻塞队列
       /* VoucherOrder voucherOrder=new VoucherOrder();

        voucherOrder.setId(voucherorderId);
        voucherOrder.setVoucherId(voucherId);
        voucherOrder.setUserId(userid);

        orderTasks.add(voucherOrder);*/



        // 发送 Kafka 消息
        try {
            kafkaProducer.sendOrder(
                    String.valueOf(voucherorderId), orderJson);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("订单投递中断，等待补偿：{}",voucherorderId, e);
        } catch (Exception e) {
            log.error("订单投递异常，等待补偿：{}", voucherorderId, e);
        }

        //消息队列和kafka都需要
        return Result.ok(voucherorderId);

    }




    /*@Override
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
       *//* Long userid = UserHolder.getUser().getId();
        //字符串是不可变型，每次tostring会创建一个新的对象，用intern可以在常量池找到同一个
        synchronized (userid.toString().intern()){
            //锁一定加在事务之前，保证事务提交之后再释放锁
            //事务只有基于代理对象才生效，直接this调用会导致事务失效，所以获取代理对象
            // (类型和实现类的接口一致，这也是为什么可以构造注入)，
            // 其实也可以构造注入
            //注意设置暴露代理对象
            IVoucherOrderService proxy = (IVoucherOrderService) AopContext.currentProxy();
            proxy.createVoucherid(voucherId);
        }*//*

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

    *//** return
     * 一个用户下一单
     * @param voucherId
     * @return
     *//*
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
        //将已经下单的用户存入redis，选择set集合，保证用户不重复
        Long add = stringRedisTemplate.opsForSet().add(RedisConstants.SECKILL_ORDER_KEY + voucherId,
                userid.toString());
        if (add==0){
            return Result.fail("用户不可重复下单");
        }
        Long remain = stringRedisTemplate.opsForValue().increment(RedisConstants.SECKILL_STOCK_KEY + voucherId, -1);
        if (remain<0){
            return Result.fail("库存不足");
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
    }*/
}
