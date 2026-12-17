#!lua
-- The shebang makes Redis check memory before the script starts: out of memory, it refuses the whole flush rather
-- than failing halfway through it (a script is atomic, but writes made before an error stay).
-- Adds one flush to the sketches, atomically, at most once (episode 10).
-- KEYS[1]        the offsets hash: partition -> next offset already applied
-- KEYS[2k], [2k+1] per bucket: its Count-Min Sketch and its sorted set of candidates (the top `keep` by estimate),
--                  scored with the estimate negated: ascending order is then most views first, and among equal
--                  estimates the lower video id first (Redis orders equal scores by member), the answer's own order
-- ARGV: error, probability, keep, then n partitions and (partition, next offset) pairs,
--       then per bucket: m, its TTL in seconds (0: none), and m (video, views) pairs.
local error, probability, keep = ARGV[1], ARGV[2], tonumber(ARGV[3])
local partitions = tonumber(ARGV[4])
local i = 5
for _ = 1, partitions do
  local applied = redis.call('HGET', KEYS[1], ARGV[i])
  -- A replay after a crash: this flush is in already. A sketch can't tell a view counted twice from two views.
  if applied and tonumber(applied) >= tonumber(ARGV[i + 1]) then return 0 end
  i = i + 2
end
local k = 2
while k <= #KEYS do
  local sketch, candidates = KEYS[k], KEYS[k + 1]
  local m, ttl = tonumber(ARGV[i]), tonumber(ARGV[i + 1]); i = i + 2
  if redis.call('EXISTS', sketch) == 0 then
    -- 8-byte counters in every window: a 4-byte counter refuses an increment past 4,294,967,295, and a counter sums
    -- every video that hashes to it, so a few big videos colliding can pass that in any window. A refused increment
    -- would fail this script after earlier increments, with the offsets unrecorded: the flush replayed forever.
    redis.call('CMS.INITBYPROB', sketch, error, probability, 'CELL_SIZE', 8)
  end
  if ttl > 0 then
    -- A bucket is dropped some time after its window has passed: sketches are fixed-size, but one per hour adds up.
    redis.call('EXPIRE', sketch, ttl, 'NX')
  end
  -- In slices: Lua's unpack has a stack limit.
  local done = 0
  while done < m do
    local slice = math.min(500, m - done)
    local args = {}
    for j = 0, slice - 1 do
      args[#args + 1] = ARGV[i + 2 * j]
      args[#args + 1] = ARGV[i + 2 * j + 1]
    end
    -- CMS.INCRBY returns each item's estimate after the increment: never below its true count, possibly above.
    local estimates = redis.call('CMS.INCRBY', sketch, unpack(args))
    for j = 1, slice do
      redis.call('ZADD', candidates, -estimates[j], args[2 * j - 1])
    end
    i = i + 2 * slice
    done = done + slice
  end
  redis.call('ZREMRANGEBYRANK', candidates, keep, -1)
  if ttl > 0 then
    redis.call('EXPIRE', candidates, ttl, 'NX')
  end
  k = k + 2
end
i = 5
for _ = 1, partitions do
  redis.call('HSET', KEYS[1], ARGV[i], ARGV[i + 1])
  i = i + 2
end
return 1
