#!lua
-- Puts a driver on a region's map. KEYS: the region's positions (GEO) and when each was seen (sorted set).
-- ARGV: driver, lng, lat, seen (ms), ttl (ms): a region nobody is in any more disappears by itself.
redis.call('GEOADD', KEYS[1], ARGV[2], ARGV[3], ARGV[1])
redis.call('ZADD', KEYS[2], ARGV[4], ARGV[1])
redis.call('PEXPIRE', KEYS[1], ARGV[5])
redis.call('PEXPIRE', KEYS[2], ARGV[5])
