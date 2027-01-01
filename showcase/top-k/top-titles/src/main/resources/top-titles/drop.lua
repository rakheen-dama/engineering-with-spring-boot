#!lua
-- KEYS[1] the snapshot. ARGV: the tombstone's revision. A newer snapshot stays.
local held = redis.call('HGET', KEYS[1], 'revision')
if not held or tonumber(held) > tonumber(ARGV[1]) then
  return 0
end
redis.call('DEL', KEYS[1])
return 1
