-- 释放占位（抢单失败回滚 / 超时释放 / 主动退回）
-- 返回：1 已释放 / 0 占位不存在或不属于该 agent
--
-- KEYS[1] = ticket:{ticketId}:owner
-- KEYS[2] = agent:{agentId}:load
-- ARGV[1] = agentId

local ownerKey = KEYS[1]
local loadKey = KEYS[2]
local agentId = ARGV[1]

local current = redis.call('GET', ownerKey)
-- 只有占位确实属于这个坐席才释放。防止 A 超时释放时误删了 B 刚抢到的占位
if current ~= agentId then
    return 0
end

redis.call('DEL', ownerKey)

local load = tonumber(redis.call('GET', loadKey) or '0')
if load > 0 then
    redis.call('DECR', loadKey)
end

return 1
