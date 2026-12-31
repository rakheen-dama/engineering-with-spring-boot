#!lua
-- A session goes off duty, for good. KEYS: the driver's hash. ARGV: session, ttl (ms).
-- Returns the region the driver has to be taken out of. Nothing if there is none, or if another session has begun since.
-- The region is kept as 'left', and said twice it is returned twice: the first time may have failed after this script.
local known = redis.call('HMGET', KEYS[1], 'session', 'region', 'left')
redis.call('HSET', KEYS[1], 'ended', ARGV[1])
redis.call('PEXPIRE', KEYS[1], ARGV[2])
if known[1] and known[1] ~= ARGV[1] then
  return {}
end
if known[2] then
  redis.call('HSET', KEYS[1], 'left', known[2])
  redis.call('HDEL', KEYS[1], 'lat', 'lng', 'region', 'at')
end
return {known[2] or known[3] or nil}
