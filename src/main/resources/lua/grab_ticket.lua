-- 抢单原子闸
-- 返回：1 抢到 / 0 已被他人抢占 / -1 坐席不在线 / -2 超出并发上限
--
-- KEYS[1] = ticket:{ticketId}:owner   占位键，值是 agentId
-- KEYS[2] = agent:{agentId}:load      在办计数
-- KEYS[3] = agent:{agentId}:state     1 在线 0 离线 2 忙碌
-- ARGV[1] = agentId
-- ARGV[2] = maxConcurrent
-- ARGV[3] = ttlSeconds

local ownerKey = KEYS[1]
local loadKey = KEYS[2]
local stateKey = KEYS[3]

local agentId = ARGV[1]
local maxLoad = tonumber(ARGV[2])
local ttl = tonumber(ARGV[3])

-- 检查 1：坐席必须在线。忙碌(2)也不允许抢——忙碌是"手上有单在写"的状态
local state = redis.call('GET', stateKey)
if state ~= '1' then
    return -1
end

-- 检查 2：在办数未达上限。这里只读不写，写在检查 3 成功之后
local load = tonumber(redis.call('GET', loadKey) or '0')
if load >= maxLoad then
    return -2
end

-- 检查 3：原子占位。SET NX 是唯一能保证"同一张单只有一个赢家"的原语
local ok = redis.call('SET', ownerKey, agentId, 'NX', 'EX', ttl)
if not ok then
    return 0
end

-- 占位成功才计数，保证计数与占位同生共死
redis.call('INCR', loadKey)
return 1
