#!lua flags=no-writes
-- Which of these friends are out. It asks again whether both say yes: that may have changed since they were listed.
-- KEYS: the copy's marker, what the athlete says, then for each friend what they say and their session.
-- ARGV: the athlete, the friends. Returns { 'being-rebuilt' } or { 'there', now (ms), then for each who is out:
-- friend, activity, type, state, distance, moving, heard }.
if redis.call('EXISTS', KEYS[1]) == 0 then
  return {'being-rebuilt'}
end
local now = redis.call('TIME')
local answer = {'there', string.format('%.0f', now[1] * 1000 + math.floor(now[2] / 1000))}
for i = 2, #ARGV do
  local ours = redis.call('HGET', KEYS[2], ARGV[i])
  local theirs = redis.call('HGET', KEYS[2 * i - 1], ARGV[1])
  if ours and theirs and string.match(ours, ':1$') and string.match(theirs, ':1$') then
    local s = redis.call('HMGET', KEYS[2 * i], 'activity', 'type', 'state', 'distance', 'moving', 'heard')
    if s[1] then
      answer[#answer + 1] = ARGV[i]
      for j = 1, 6 do
        answer[#answer + 1] = s[j]
      end
    end
  end
end
return answer
