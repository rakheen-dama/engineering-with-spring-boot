#!lua
-- KEYS: the copy's marker, the token of whoever is copying. ARGV: our token, how long it holds (ms).
-- Returns { 'whole' }, { 'busy' } (somebody else is copying) or { 'ours' }. Our own token may be there already: we
-- took it and never heard the answer, or couldn't give it back.
if redis.call('EXISTS', KEYS[1]) == 1 then
  return {'whole'}
end
local holder = redis.call('GET', KEYS[2])
if holder and holder ~= ARGV[1] then
  return {'busy'}
end
redis.call('SET', KEYS[2], ARGV[1], 'PX', ARGV[2])
return {'ours'}
