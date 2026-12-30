#!lua
-- Episode 5's redis-ttl. KEYS: the driver's lock. ARGV: offer, window (ms).
-- Asked again for the same offer (the answer got lost), it is still that offer's lock.
if redis.call('SET', KEYS[1], ARGV[1], 'NX', 'PX', ARGV[2]) then
  return 1
end
return redis.call('GET', KEYS[1]) == ARGV[1] and 1 or 0
