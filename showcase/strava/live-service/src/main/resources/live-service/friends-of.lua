#!lua flags=no-writes
-- Whom an athlete says yes to. KEYS: the copy's marker, what the athlete says. Returns { 'being-rebuilt' } or
-- { 'there', friend, friend ... }.
if redis.call('EXISTS', KEYS[1]) == 0 then
  return {'being-rebuilt'}
end
local said = redis.call('HGETALL', KEYS[2])
local answer = {'there'}
for i = 1, #said, 2 do
  if string.match(said[i + 1], ':1$') then
    answer[#answer + 1] = said[i]
  end
end
return answer
