-- Reconciliation rollback of one journal entry that cannot be persisted (docs/design/01-architecture.md 3.4).
-- Idempotent: does nothing unless the journal entry still exists. Never creates keys.
--
-- KEYS[1] stock of the entry's prize   KEYS[2] budget   KEYS[3] user-total   KEYS[4] user-daily of the entry's day
-- KEYS[5] journal   KEYS[6] journal-idx
-- ARGV[1] participationId
-- Returns 1 when reverted, 0 when the entry was already gone.
local entry = redis.call('HGET', KEYS[5], ARGV[1])
if not entry then
    return 0
end
local parts = {}
for part in string.gmatch(entry, '([^|]+)') do
    parts[#parts + 1] = part
end
local userId, prizeId, cost = parts[1], parts[2], tonumber(parts[4])

if prizeId ~= '0' then
    if redis.call('EXISTS', KEYS[1]) == 1 then
        redis.call('INCR', KEYS[1])
    end
    if cost > 0 and redis.call('EXISTS', KEYS[2]) == 1 then
        redis.call('INCRBY', KEYS[2], cost)
    end
end
for _, key in ipairs({KEYS[3], KEYS[4]}) do
    if tonumber(redis.call('HGET', key, userId) or '0') > 0 then
        redis.call('HINCRBY', key, userId, -1)
    end
end
redis.call('HDEL', KEYS[5], ARGV[1])
redis.call('ZREM', KEYS[6], ARGV[1])
return 1
