#!lua flags=no-writes
-- A board that is kept with every event. KEYS: the marker, the board. ARGV: how many, the athlete who asks.
-- Returns { 'being-rebuilt' } or { 'there', their rank from 0 or '', their metres or '', athlete, metres ... }.
if redis.call('EXISTS', KEYS[1]) == 0 then
  return {'being-rebuilt'}
end
local rank = redis.call('ZREVRANK', KEYS[2], ARGV[2])
local answer = {'there', rank and tostring(rank) or '', redis.call('ZSCORE', KEYS[2], ARGV[2]) or ''}
for _, part in ipairs(redis.call('ZRANGE', KEYS[2], 0, ARGV[1] - 1, 'REV', 'WITHSCORES')) do
  answer[#answer + 1] = part
end
return answer
