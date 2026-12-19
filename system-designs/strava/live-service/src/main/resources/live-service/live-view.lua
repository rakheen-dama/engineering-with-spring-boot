#!lua
-- A friend's poll: the session, and the points that arrived after their cursor. One script, so the points are always
-- those of the activity it names, even if the next run starts at this moment.
-- KEYS: the session hash, the points. ARGV: the activity the cursor was taken in, the cursor.
-- Returns {} if the athlete isn't live, else { activity, type, state, distance, moving, next, point, point ... }.
local s = redis.call('HMGET', KEYS[1], 'activity', 'type', 'state', 'distance', 'moving')
if not s[1] then
  return {}
end
local since = s[1] == ARGV[1] and ARGV[2] or '0'
local arrived = redis.call('ZRANGE', KEYS[2], '(' .. since, '+inf', 'BYSCORE', 'WITHSCORES')
local answer = { s[1], s[2], s[3], s[4], s[5], since }
for i = 1, #arrived, 2 do
  answer[#answer + 1] = arrived[i]
  answer[6] = arrived[i + 1]
end
return answer
