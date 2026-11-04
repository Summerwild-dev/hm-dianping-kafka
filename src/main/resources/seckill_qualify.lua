--定义3个变量，stockkey,orderkey,userid,
local stock=tonumber(redis.call('GET',KEYS[1]))
local orderkey=KEYS[2]
local userid=ARGV[1]

--依次校验
if stock<=0  then
 return 1
end

--集合可以通过sismember来判断,orderkey不存在会返回0,这里要显示判断，在lua脚本中，数值0也是true
if redis.call('SISMEMBER',orderkey,userid)==1 then
    return 2
end

--扣减库存并加入下单用户
redis.call('DECR',KEYS[1])
redis.call('SADD',orderkey,userid)
return 0
