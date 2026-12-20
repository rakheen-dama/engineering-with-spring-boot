#!lua
-- Takes an update of an athlete's live session, all or nothing.
-- KEYS: the session (hash), the points (sorted set). ARGV: ttl (s), ttl once finished (s), activity id, type, state,
-- distance (m), moving (s), then the points, each "seq|lat|lon|at".
--
-- A point's score is the order it arrived in, not its place in the recording: a friend asks for "everything after
-- arrival n", and a point that was overtaken on the way still comes after n. Sent twice, it keeps its first score.
-- The count starts at the time in microseconds, so a session that expired or was lost, and began again, doesn't hand
-- out numbers that a friend has seen.
--
-- It holds as many points as the longest recording has, and no more: one athlete must not fill the Redis that
-- everybody's boards are in. What comes after that is left out, the rest of the update counts.
local AT_MOST = 50000
local current = redis.call('HGET', KEYS[1], 'activity')
if current and ARGV[3] < current then
  return {'ignored'}   -- a late message of an earlier activity (ids sort by start time)
end
local now = redis.call('TIME')
if current ~= ARGV[3] then
  redis.call('DEL', KEYS[1], KEYS[2])
  redis.call('HSET', KEYS[1], 'activity', ARGV[3], 'type', ARGV[4], 'state', ARGV[5], 'distance', 0, 'moving', 0,
    'arrivals', string.format('%.0f', now[1] * 1000000 + now[2]))
end
local arrivals = tonumber(redis.call('HGET', KEYS[1], 'arrivals'))
local room = AT_MOST - redis.call('ZCARD', KEYS[2])
for i = 8, #ARGV do
  if room <= 0 then
    break
  end
  local added = redis.call('ZADD', KEYS[2], 'NX', string.format('%.0f', arrivals + 1), ARGV[i])
  arrivals = arrivals + added
  room = room - added
end
redis.call('HSET', KEYS[1], 'arrivals', string.format('%.0f', arrivals),
  'heard', string.format('%.0f', now[1] * 1000 + math.floor(now[2] / 1000)))
if redis.call('HGET', KEYS[1], 'state') ~= 'FINISHED' then
  redis.call('HSET', KEYS[1], 'state', ARGV[5])
end
if tonumber(ARGV[6]) >= tonumber(redis.call('HGET', KEYS[1], 'distance')) then
  redis.call('HSET', KEYS[1], 'distance', ARGV[6], 'moving', ARGV[7])
end
local ttl = redis.call('HGET', KEYS[1], 'state') == 'FINISHED' and ARGV[2] or ARGV[1]
redis.call('EXPIRE', KEYS[1], ttl)
redis.call('EXPIRE', KEYS[2], ttl)
return {'taken'}
