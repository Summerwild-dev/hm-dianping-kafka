package com.hmdp.kafka;

import com.hmdp.utils.RedisConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
/**
 * 补偿发送失败
 */
public class OrderRetryTask {

    private final StringRedisTemplate stringRedisTemplate;

    private final KafkaProducer kafkaProducer;

    @Scheduled(fixedDelay = 10000)
    public void retryOrders() {

        Map<String, String> orders = stringRedisTemplate
                .<String, String>opsForHash()
                .entries(RedisConstants.SECKILL_PENDING_KEY);


        for (Map.Entry<String, String> entry : orders.entrySet()) {

            try {
                kafkaProducer.sendOrder(
                        entry.getKey(),
                        entry.getValue()
                );
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                log.error("订单补偿发送失败：{}", entry.getKey(), e);
                // 本轮结束，下轮继续尝试
                break;
            }
        }
    }
}