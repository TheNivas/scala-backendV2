local t = redis.call('TIME')
local now = tonumber(t[1]) + tonumber(t[2])/1000000
local capacity,rate,cost,ttl = tonumber(ARGV[1]),tonumber(ARGV[2]),tonumber(ARGV[3]),tonumber(ARGV[4])
local state = redis.call('HMGET', KEYS[1], 'tokens', 'at')
local at = tonumber(state[2]) or now
local tokens = math.min(capacity,(tonumber(state[1]) or capacity)+math.max(0,now-at)*rate)
local retry = 0
if tokens >= cost then tokens = tokens-cost else retry = math.ceil((cost-tokens)/rate) end
redis.call('HSET', KEYS[1], 'tokens', tokens, 'at', math.max(now,at))
redis.call('EXPIRE', KEYS[1], ttl)
return retry
