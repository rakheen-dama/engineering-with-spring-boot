#!lua
-- The top of a window: its days' boards merged into one (kept for a few seconds), then the first k.
-- KEYS: the merged board, then the days' boards. ARGV: k, the merged board's lifetime in ms.
-- A script, so of all the readers that find it expired, one merges and the others wait for that.
if redis.call('EXISTS', KEYS[1]) == 0 then
  redis.call('ZUNIONSTORE', KEYS[1], #KEYS - 1, unpack(KEYS, 2))
  redis.call('PEXPIRE', KEYS[1], ARGV[2])
end
return redis.call('ZRANGE', KEYS[1], 0, ARGV[1] - 1, 'REV', 'WITHSCORES')
