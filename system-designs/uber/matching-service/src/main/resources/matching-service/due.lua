#!lua
-- Takes the messages that are due. KEYS: the delay queue. ARGV: now, until when they are ours (ms).
-- A message stays in the queue until its work is done (as in SQS, with its visibility timeout): if this instance dies,
-- it is due again.
local due = redis.call('ZRANGE', KEYS[1], '-inf', ARGV[1], 'BYSCORE', 'LIMIT', 0, 50)
for _, message in ipairs(due) do
  redis.call('ZADD', KEYS[1], ARGV[2], message)
end
return due
