-- Gives back a count after a final send failure (PRD 6.12 rule 5); never below zero.
-- KEYS[1] = mkt:reach:freq:{userId}:{yyyyMMdd}
-- ARGV[1] = channel, ARGV[2] = counts toward global (1/0), ARGV[3] = message marker ('' for none)
-- With a marker only a counted message gives its count back, once.
local function decrement(field)
    local value = tonumber(redis.call('HGET', KEYS[1], field) or '0')
    if value > 0 then
        redis.call('HINCRBY', KEYS[1], field, -1)
    end
end
if redis.call('EXISTS', KEYS[1]) == 0 then
    return 0
end
local marker = ARGV[3] or ''
if marker ~= '' and redis.call('HDEL', KEYS[1], 'm:' .. marker) == 0 then
    return 0
end
decrement(ARGV[1])
if ARGV[2] == '1' then
    decrement('TOTAL')
end
return 1
