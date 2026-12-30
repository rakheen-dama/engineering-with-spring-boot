#!lua
-- Only by the offer that holds it: by now the lock may have run out and be somebody else's.
if redis.call('GET', KEYS[1]) == ARGV[1] then
  redis.call('DEL', KEYS[1])
end
