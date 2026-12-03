--定义3个变量，stockkey,orderkey,userid,
local stock=tonumber(redis.call('GET',KEYS[1]))
local orderkey=KEYS[2]
local userId=ARGV[1]
--local streamKey=KEYS[3]

--local voucherId=ARGV[2]
local voucherOrderId=ARGV[2]


--待发送订单的key
local pendingKey = KEYS[3]
--订单的json信息
local orderJson = ARGV[3]

--依次校验
if not stock or stock <= 0 then
 return 1
end

--集合可以通过sismember来判断,orderkey不存在会返回0,这里要显示判断，在lua脚本中，数值0也是true
if redis.call('SISMEMBER',orderkey,userId)==1 then
    return 2
end

--扣减库存并加入下单用户
redis.call('DECR',KEYS[1])
redis.call('SADD',orderkey,userId)


-- 保存待发送订单
redis.call('HSET', pendingKey, voucherOrderId, orderJson)

--给消息队列发消息，也就是传递voucherorder的信息,*默认生成消息id，kafka不需要向stream添加消息
--redis.call('XADD',streamKey,'*','id',orderId,'voucherId',voucherId,'userId',userId)
return 0
