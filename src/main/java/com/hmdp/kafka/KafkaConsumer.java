package com.hmdp.kafka;


import cn.hutool.json.JSONUtil;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.service.IVoucherOrderService;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class KafkaConsumer {

   @Autowired
    private IVoucherOrderService voucherOrderService;

    @KafkaListener(
            topics = "seckill-order-v1",
            groupId = "seckill-order-group"
    )
    public void consume(ConsumerRecord<String, String> record,
                        Acknowledgment ack) {

        VoucherOrder order = JSONUtil.toBean(
                record.value(), VoucherOrder.class
        );

        // 执行事务下单
         voucherOrderService.handleVoucherOrder(order);

        // 事务提交后确认消费
        ack.acknowledge();

        log.info("订单消费完成：{}，分区：{}，Offset：{}",
                order.getId(),
                record.partition(),
                record.offset());
    }
}