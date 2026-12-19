local hash, order = KEYS[1], KEYS[2]
local op, sid, jti, cap = ARGV[1], ARGV[2], ARGV[3], tonumber(ARGV[4])
local t = redis.call('TIME')
local now = tonumber(t[1])*1000000 + tonumber(t[2])
local function revoke(id)
  local old = redis.call('HGET',hash,id)
  if old then
    redis.call('SET','jwt:revoked:'..old,'1','EX',600)
    redis.call('HDEL',hash,id)
    redis.call('ZREM',order,id)
  end
  return old
end
for _,id in ipairs(redis.call('ZRANGEBYSCORE',order,'-inf',now-2592000000000)) do revoke(id) end
if op == 'list' then return redis.call('ZREVRANGE',order,0,-1) end
if op == 'check' then
  if redis.call('EXISTS','jwt:revoked:'..jti)==0 and redis.call('HGET',hash,sid)==jti then return 1 end
  return 0
end
if op == 'remove' then return revoke(sid) and 1 or 0 end
if op == 'rotate' then
  if not revoke(sid) then return 0 end
elseif op ~= 'open' then return 0 end
redis.call('HSET',hash,sid,jti)
redis.call('ZADD',order,now,sid)
while redis.call('ZCARD',order)>cap do revoke(redis.call('ZRANGE',order,0,0)[1]) end
redis.call('EXPIRE',order,2592000)
redis.call('EXPIRE',hash,2592000)
return 1
