#!lua
-- The board of a window: its days' boards added up, kept for a few seconds. A script, so of all the readers that find it
-- expired one merges and the others wait for that. KEYS: the marker, the merged board, then the days' boards.
-- ARGV: how many, the athlete who asks, how long a merged board is kept (ms).
-- Returns { 'being-rebuilt' } or { 'there', their rank from 0 or '', their metres or '', its age (ms), athlete, metres ... }.
if redis.call('EXISTS', KEYS[1]) == 0 then
  return {'being-rebuilt'}
end
if redis.call('EXISTS', KEYS[2]) == 0 then
  redis.call('ZUNIONSTORE', KEYS[2], #KEYS - 2, unpack(KEYS, 3))
  redis.call('PEXPIRE', KEYS[2], ARGV[3])
end
local left = redis.call('PTTL', KEYS[2])
local rank = redis.call('ZREVRANK', KEYS[2], ARGV[2])
local answer = {'there', rank and tostring(rank) or '', redis.call('ZSCORE', KEYS[2], ARGV[2]) or '',
  tostring(left < 0 and 0 or ARGV[3] - left)}
for _, part in ipairs(redis.call('ZRANGE', KEYS[2], 0, ARGV[1] - 1, 'REV', 'WITHSCORES')) do
  answer[#answer + 1] = part
end
return answer
