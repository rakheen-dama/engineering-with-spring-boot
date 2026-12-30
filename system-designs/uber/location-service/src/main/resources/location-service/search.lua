#!lua
-- The nearest drivers in some regions of this shard, asked once for all of them.
-- KEYS: positions and seen times of each region, in pairs. ARGV: lng, lat, radius (m), limit, cutoff (ms; '' = keep all).
-- Returns driver, metres, seen for each. A GEO key is a sorted set of places, and Redis can't expire one member of it:
-- whoever hasn't been seen since the cutoff is taken out here, before the search.
local found = {}
for i = 1, #KEYS, 2 do
  if ARGV[5] ~= '' then
    repeat
      local gone = redis.call('ZRANGE', KEYS[i + 1], '-inf', '(' .. ARGV[5], 'BYSCORE', 'LIMIT', 0, 1000)
      if #gone > 0 then
        redis.call('ZREM', KEYS[i], unpack(gone))
        redis.call('ZREM', KEYS[i + 1], unpack(gone))
      end
    until #gone < 1000
  end
  local near = redis.call('GEOSEARCH', KEYS[i], 'FROMLONLAT', ARGV[1], ARGV[2], 'BYRADIUS', ARGV[3], 'm', 'ASC',
    'COUNT', ARGV[4], 'WITHDIST')
  for _, driver in ipairs(near) do
    found[#found + 1] = driver[1]
    found[#found + 1] = driver[2]
    found[#found + 1] = redis.call('ZSCORE', KEYS[i + 1], driver[1]) or '0'
  end
end
return found
