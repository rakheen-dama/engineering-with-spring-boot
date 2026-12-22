#!lua
-- Puts athletes at exactly these metres, all or nothing. Doing it again changes nothing.
-- KEYS: the rebuild's token, then a board for every entry. ARGV: the latest moment (ms, Redis's time), the token of the
-- rebuild that writes or '' for an event, then for every entry athlete, metres, and when the board expires (ms) or ''.
--
-- Too late: whoever sent this has given up and let go of the athlete's lock, so somebody else may have written newer
-- metres since. Lost: Redis lost its memory since the rebuild began, or another one has begun.
local now = redis.call('TIME')
if now[1] * 1000 + math.floor(now[2] / 1000) >= tonumber(ARGV[1]) then
  return {'late'}
end
if ARGV[2] ~= '' and redis.call('GET', KEYS[1]) ~= ARGV[2] then
  return {'lost'}
end
for i = 2, #KEYS do
  local at = 3 * i - 3
  if tonumber(ARGV[at + 1]) == 0 then
    redis.call('ZREM', KEYS[i], ARGV[at])
  else
    redis.call('ZADD', KEYS[i], ARGV[at + 1], ARGV[at])
  end
  if ARGV[at + 2] ~= '' then
    redis.call('PEXPIREAT', KEYS[i], ARGV[at + 2])
  end
end
return {'done'}
