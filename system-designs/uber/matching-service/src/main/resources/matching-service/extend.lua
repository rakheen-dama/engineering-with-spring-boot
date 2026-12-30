#!lua
-- KEYS: the driver's lock. ARGV: offer, window (ms). A lock that has been lost is not taken again.
if redis.call('GET', KEYS[1]) == ARGV[1] then
  redis.call('PEXPIRE', KEYS[1], ARGV[2])
end
