#!lua
-- Takes a driver who went off duty off a region's map, and leaves a mark that stops a ping of that session which is still
-- under way. KEYS: positions, seen, the mark. ARGV: driver, session, how long the mark stays (ms).
redis.call('ZREM', KEYS[1], ARGV[1])
redis.call('ZREM', KEYS[2], ARGV[1])
redis.call('SET', KEYS[3], ARGV[2], 'PX', ARGV[3])
return {}
