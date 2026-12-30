#!lua
-- The next turn of a ride's search. KEYS: the ride, the delay queue.
-- ARGV: ride id, the turn that ended, 'checked' or 'naive', when to look again if this instance dies now (ms), and what
-- ended it: 'message' (which is done with then) or 'answer'.
-- Returns the new turn, or 0 if there is nothing to do. The check and the step are one script, so when a decline and a
-- timeout arrive together only one of them moves the ride on.
if ARGV[5] == 'message' then
  redis.call('ZREM', KEYS[2], ARGV[1] .. '|' .. ARGV[2])
end
local turn = redis.call('HGET', KEYS[1], 'turn')
if not turn or (ARGV[3] == 'checked' and turn ~= ARGV[2]) then
  return 0
end
turn = redis.call('HINCRBY', KEYS[1], 'turn', 1)
redis.call('HDEL', KEYS[1], 'offer')
redis.call('ZADD', KEYS[2], ARGV[4], ARGV[1] .. '|' .. turn)
return turn
