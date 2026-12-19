#!lua
-- Keeps the newest event of a pair. KEYS: the athlete's friends (hash). ARGV: the friend, the event's offset in the
-- topic, 1 or 0 (accepted). Events come again (a restart, a rebuild of the copy next to the listener): an older one
-- must not bring back a friend who was turned away since.
local known = redis.call('HGET', KEYS[1], ARGV[1])
if not known or tonumber(string.match(known, '^%d+')) < tonumber(ARGV[2]) then
  redis.call('HSET', KEYS[1], ARGV[1], ARGV[2] .. ':' .. ARGV[3])
end
return redis.status_reply('OK')
