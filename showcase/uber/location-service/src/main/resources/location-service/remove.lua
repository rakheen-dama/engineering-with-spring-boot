#!lua
-- Takes a driver off a region's map. KEYS: positions, seen. ARGV: driver, before (ms; '' = always).
-- With a time, only if they were last seen there before it: a ping that was overtaken doesn't undo the newer one.
if ARGV[2] ~= '' then
  local seen = redis.call('ZSCORE', KEYS[2], ARGV[1])
  if seen and tonumber(seen) >= tonumber(ARGV[2]) then
    return {}
  end
end
redis.call('ZREM', KEYS[1], ARGV[1])
redis.call('ZREM', KEYS[2], ARGV[1])
return {}
