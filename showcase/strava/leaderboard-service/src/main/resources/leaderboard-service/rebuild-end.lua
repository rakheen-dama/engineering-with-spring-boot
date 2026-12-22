#!lua
-- Every board is written. KEYS: the marker, the rebuild's token. ARGV: our token. If Redis lost its memory since we began,
-- the token went with the first boards, and nothing is marked. Returns { 'marked' } or { 'lost' }.
if redis.call('GET', KEYS[2]) ~= ARGV[1] then
  return {'lost'}
end
redis.call('SET', KEYS[1], 'whole')
redis.call('DEL', KEYS[2])
return {'marked'}
