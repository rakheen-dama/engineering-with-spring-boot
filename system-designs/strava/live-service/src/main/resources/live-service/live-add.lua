#!lua
-- Adds points to an athlete's live session, all or nothing.
-- KEYS: the session hash, the points (sorted set). ARGV: ttl (s), ttl once finished (s), activity id, type, state,
-- distance (m), moving (s), then the points, each "seq|lat|lon|at".
--
-- A point's score is the order it arrived in, not its place in the recording: a friend asks for "everything after
-- arrival n", and a point that was overtaken on the way still comes after n. Sent twice, it keeps its first score.
-- The count starts at the time in microseconds, so a session that expired and began again doesn't hand out numbers
-- that a friend has seen.
local current = redis.call('HGET', KEYS[1], 'activity')
if current and ARGV[3] < current then
  return redis.call('HGET', KEYS[1], 'arrivals')   -- a late message of an earlier activity (ids sort by start time)
end
if current ~= ARGV[3] then
  redis.call('DEL', KEYS[1], KEYS[2])
  local now = redis.call('TIME')
  redis.call('HSET', KEYS[1], 'activity', ARGV[3], 'type', ARGV[4], 'state', ARGV[5], 'distance', 0, 'moving', 0,
    'arrivals', string.format('%.0f', now[1] * 1000000 + now[2]))
end
local arrivals = tonumber(redis.call('HGET', KEYS[1], 'arrivals'))
for i = 8, #ARGV do
  arrivals = arrivals + redis.call('ZADD', KEYS[2], 'NX', string.format('%.0f', arrivals + 1), ARGV[i])
end
redis.call('HSET', KEYS[1], 'arrivals', string.format('%.0f', arrivals))
if redis.call('HGET', KEYS[1], 'state') ~= 'FINISHED' then
  redis.call('HSET', KEYS[1], 'state', ARGV[5])
end
if tonumber(ARGV[6]) >= tonumber(redis.call('HGET', KEYS[1], 'distance')) then
  redis.call('HSET', KEYS[1], 'distance', ARGV[6], 'moving', ARGV[7])
end
local ttl = redis.call('HGET', KEYS[1], 'state') == 'FINISHED' and ARGV[2] or ARGV[1]
redis.call('EXPIRE', KEYS[1], ttl)
redis.call('EXPIRE', KEYS[2], ttl)
return string.format('%.0f', arrivals)
