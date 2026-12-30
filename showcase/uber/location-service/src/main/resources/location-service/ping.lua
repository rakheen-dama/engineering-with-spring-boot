#!lua
-- What is known about one driver, wherever they are. KEYS: the driver's hash.
-- ARGV: session, seq, lat, lng, region, at (ms), ttl (ms).
-- Returns the region they were in before and whether they are on a ride (1 or 0). Nothing if this session has gone off duty,
-- or if a newer ping of it was here first; another session begins to count again.
local known = redis.call('HMGET', KEYS[1], 'session', 'seq', 'region', 'busy', 'ended')
if known[5] == ARGV[1] or (known[1] == ARGV[1] and tonumber(ARGV[2]) <= tonumber(known[2])) then
  return {}
end
redis.call('HSET', KEYS[1], 'session', ARGV[1], 'seq', ARGV[2], 'lat', ARGV[3], 'lng', ARGV[4], 'region', ARGV[5], 'at', ARGV[6])
redis.call('PEXPIRE', KEYS[1], ARGV[7])
return {known[3] or '', known[4] or '0'}
