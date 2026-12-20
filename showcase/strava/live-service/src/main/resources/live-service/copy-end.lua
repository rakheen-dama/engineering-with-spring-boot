#!lua
-- KEYS: the copy's marker, the token of whoever is copying. ARGV: our token, 1 if everything is written, else 0.
-- The token is gone if Redis lost its memory since the copy began, and with it the first part of the copy: then
-- nothing is marked. Returns { 'marked' }, { 'given-up' } or { 'lost' }.
if redis.call('GET', KEYS[2]) ~= ARGV[1] then
  return {'lost'}
end
redis.call('DEL', KEYS[2])
if ARGV[2] == '1' then
  redis.call('SET', KEYS[1], 'whole')
  return {'marked'}
end
return {'given-up'}
