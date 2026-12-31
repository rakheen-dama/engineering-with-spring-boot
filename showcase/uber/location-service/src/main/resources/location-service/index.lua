#!lua
-- Puts a driver on a region's map. KEYS: the region's positions (GEO), when each was seen (sorted set), the driver's mark
-- that they have gone. ARGV: driver, session, lng, lat, at (ms), ttl (ms): a region nobody is in any more disappears by itself.
-- Nothing if this session has gone off duty, or if they are there with a later time.
if redis.call('GET', KEYS[3]) == ARGV[2] then
  return {}
end
local seen = redis.call('ZSCORE', KEYS[2], ARGV[1])
if seen and tonumber(seen) > tonumber(ARGV[5]) then
  return {}
end
redis.call('GEOADD', KEYS[1], ARGV[3], ARGV[4], ARGV[1])
redis.call('ZADD', KEYS[2], ARGV[5], ARGV[1])
redis.call('PEXPIRE', KEYS[1], ARGV[6])
redis.call('PEXPIRE', KEYS[2], ARGV[6])
return {}
