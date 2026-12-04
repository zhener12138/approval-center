-- 派单路径的 Redis 占位。
--
-- 背景：自动派单走的是纯 DB 条件更新（grabCas），绕过了 Lua 闸门。
-- 压测暴露出后果：DB 里 owner_id 有值，但 Redis 里 ticket:{id}:owner 不存在。
-- 于是 ① 别的坐席的 Lua 闸门放行（它以为没人占）→ DB CAS 失败 → 白白打一次库；
-- ② 到期释放走 release Lua 时 GET ownerKey 拿不到 agentId → 不加回 load → 计数只增不减。
-- 压测里 OVER_LIMIT 与 DB_REJECTED 加起来两万多条，就是这么来的。
--
-- 所以派单必须补这一步：先占 Redis，再改 DB，失败就回滚。
-- 语义与 grab_ticket.lua 对齐，只是不判在线状态（派单只发给在线坐席）。
--
-- KEYS[1] = ticket:{id}:owner
-- KEYS[2] = agent:{id}:load
-- ARGV[1] = agentId
-- ARGV[2] = ttlSeconds
-- 返回 1 占用成功 / 0 已被别人占
local ownerKey = KEYS[1]
local loadKey = KEYS[2]
local agentId = ARGV[1]
local ttl = tonumber(ARGV[2])

local ok = redis.call('SET', ownerKey, agentId, 'NX', 'EX', ttl)
if not ok then
  return 0
end
redis.call('INCR', loadKey)
return 1