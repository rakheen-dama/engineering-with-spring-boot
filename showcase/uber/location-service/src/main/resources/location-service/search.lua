#!lua
-- The nearest drivers in some regions of this server, asked once for all of them.
-- KEYS: positions and seen of each region, in pairs. ARGV: lng, lat, radius (m), limit, cutoff (ms).
-- Returns driver, metres, lng, lat, seen (ms) for each. Redis can't expire one member of a set: whoever was last seen before
-- the cutoff is taken out here, before the search.
local found = {}
for i = 1, #KEYS, 2 do
  repeat
    local silent = redis.call('ZRANGE', KEYS[i + 1], '-inf', '(' .. ARGV[5], 'BYSCORE', 'LIMIT', 0, 1000)
    if #silent > 0 then
      redis.call('ZREM', KEYS[i], unpack(silent))
      redis.call('ZREM', KEYS[i + 1], unpack(silent))
    end
  until #silent < 1000
  local near = redis.call('GEOSEARCH', KEYS[i], 'FROMLONLAT', ARGV[1], ARGV[2], 'BYRADIUS', ARGV[3], 'm', 'ASC',
    'COUNT', ARGV[4], 'WITHCOORD', 'WITHDIST')
  for _, driver in ipairs(near) do
    found[#found + 1] = driver[1]
    found[#found + 1] = driver[2]
    found[#found + 1] = driver[3][1]
    found[#found + 1] = driver[3][2]
    found[#found + 1] = redis.call('ZSCORE', KEYS[i + 1], driver[1]) or '0'
  end
end
return found
