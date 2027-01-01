#!lua
-- KEYS[1] the snapshot. ARGV: its revision, its JSON. Never puts an older one over a newer one; compared as numbers.
local held = redis.call('HGET', KEYS[1], 'revision')
if held and tonumber(held) >= tonumber(ARGV[1]) then
  return 0
end
redis.call('HSET', KEYS[1], 'revision', ARGV[1], 'json', ARGV[2])
return 1
