#!lua
-- KEYS: a region's positions and seen times. ARGV: driver.
redis.call('ZREM', KEYS[1], ARGV[1])
redis.call('ZREM', KEYS[2], ARGV[1])
