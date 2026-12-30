#!lua
-- A driver got onto a ride, or off it. KEYS: the driver's hash. ARGV: busy (1 or 0), version, ttl (ms).
-- Returns where they are, or nothing if a newer event has been here already. The same event again is done again: the
-- first time may have failed after this script.
local version = redis.call('HGET', KEYS[1], 'version')
if version and tonumber(ARGV[2]) < tonumber(version) then
  return {}
end
redis.call('HSET', KEYS[1], 'busy', ARGV[1], 'version', ARGV[2])
redis.call('PEXPIRE', KEYS[1], ARGV[3])
local place = redis.call('HMGET', KEYS[1], 'region', 'lat', 'lng', 'at')
return {place[1] or '', place[2] or '', place[3] or '', place[4] or ''}
