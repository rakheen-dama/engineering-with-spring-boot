#!lua flags=no-writes
-- A poll: may they look, the session, and the points that arrived after their cursor. One script, so a friend who was
-- turned away a moment ago sees nothing, and the points are always those of the activity that is named.
-- KEYS: the copy's marker, what the athlete says about others, what the viewer says, the session, the points.
-- ARGV: the athlete, the viewer, the activity the cursor was taken in, the cursor.
-- Returns { 'being-rebuilt' }, { 'not-live' }, or { 'live', now (ms), activity, type, state, distance, moving, heard,
-- next, point, point ... }.
if ARGV[1] ~= ARGV[2] then
  if redis.call('EXISTS', KEYS[1]) == 0 then
    return {'being-rebuilt'}
  end
  local theirs = redis.call('HGET', KEYS[2], ARGV[2])
  local ours = redis.call('HGET', KEYS[3], ARGV[1])
  if not (theirs and ours and string.match(theirs, ':1$') and string.match(ours, ':1$')) then
    return {'not-live'}
  end
end
local s = redis.call('HMGET', KEYS[4], 'activity', 'type', 'state', 'distance', 'moving', 'heard')
if not s[1] then
  return {'not-live'}
end
local now = redis.call('TIME')
local since = s[1] == ARGV[3] and ARGV[4] or '0'
local arrived = redis.call('ZRANGE', KEYS[5], '(' .. since, '+inf', 'BYSCORE', 'WITHSCORES')
local answer = { 'live', string.format('%.0f', now[1] * 1000 + math.floor(now[2] / 1000)),
  s[1], s[2], s[3], s[4], s[5], s[6], since }
for i = 1, #arrived, 2 do
  answer[#answer + 1] = arrived[i]
  answer[9] = arrived[i + 1]
end
return answer
