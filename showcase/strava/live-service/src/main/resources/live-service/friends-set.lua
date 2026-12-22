#!lua
-- Keeps the newest of what an athlete says about others, by version. KEYS: the athlete's friends (hash). ARGV: friend,
-- version, 1 or 0 (accepted), again and again. Events come twice, late, and from the listener and the copy side by side:
-- an older one must not bring back a friend who was turned away since.
for i = 1, #ARGV, 3 do
  local known = redis.call('HGET', KEYS[1], ARGV[i])
  if not known or tonumber(string.match(known, '^%d+')) < tonumber(ARGV[i + 1]) then
    redis.call('HSET', KEYS[1], ARGV[i], ARGV[i + 1] .. ':' .. ARGV[i + 2])
  end
end
return {'kept'}
