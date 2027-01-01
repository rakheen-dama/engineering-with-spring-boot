#!lua
-- KEYS[1] this fill, KEYS[2] the marker: everything that the topic held has been written since the fill began.
if redis.call('DEL', KEYS[1]) == 0 then
  return 0
end
redis.call('SET', KEYS[2], '1')
return 1
