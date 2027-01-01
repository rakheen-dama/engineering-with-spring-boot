#!lua
-- KEYS[1] this fill. If Redis loses its memory before the fill is over, this is gone too.
redis.call('SET', KEYS[1], '1', 'EX', 60)
return 1
