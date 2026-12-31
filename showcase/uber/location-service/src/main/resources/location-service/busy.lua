#!lua
-- A driver got onto a ride, or off it. KEYS: the driver's hash. ARGV: busy (1 or 0), version, ttl (ms).
-- Returns region, lat, lng, at and session as far as they are known, or nothing if a newer event was here first. The same
-- version again does the same again: the first time may have failed after this script.
local version = redis.call('HGET', KEYS[1], 'version')
if version and tonumber(ARGV[2]) < tonumber(version) then
  return {}
end
redis.call('HSET', KEYS[1], 'busy', ARGV[1], 'version', ARGV[2])
redis.call('PEXPIRE', KEYS[1], ARGV[3])
local known = redis.call('HMGET', KEYS[1], 'region', 'lat', 'lng', 'at', 'session')
return {known[1] or '', known[2] or '', known[3] or '', known[4] or '', known[5] or ''}
