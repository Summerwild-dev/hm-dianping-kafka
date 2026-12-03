package com.hmdp.kafka;



import com.hmdp.utils.RedisConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Slf4j
@Component

public class KafkaProducer {

    @Autowired
    private  KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;


    public void sendOrder(String orderId, String message)
            throws Exception {

        // 等待 Kafka 确认
        kafkaTemplate.send("seckill-order-v1", orderId, message)
                .get(5, TimeUnit.SECONDS);

        // 确认发送成功后，删除待发送记录
        stringRedisTemplate.opsForHash().delete(
                RedisConstants.SECKILL_PENDING_KEY,
                orderId
        );

        log.info("订单消息发送成功：{}", orderId);
    }
}
