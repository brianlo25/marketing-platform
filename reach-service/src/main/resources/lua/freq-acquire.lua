-- Atomic frequency check and count (docs/design/05-redis-keys.md section 3, PRD 6.12 rule 3).
-- KEYS[1] = mkt:reach:freq:{userId}:{yyyyMMdd}
-- ARGV[1] = channel, ARGV[2] = global cap, ARGV[3] = channel cap, ARGV[4] = counts toward global (1/0),
-- ARGV[5] = TTL seconds
-- Returns 'OK', 'CHANNEL_CAPPED' or 'GLOBAL_CAPPED'.
local channel = ARGV[1]
local channelCount = tonumber(redis.call('HGET', KEYS[1], channel) or '0')
if channelCount >= tonumber(ARGV[3]) then
    return 'CHANNEL_CAPPED'
end
local global = ARGV[4] == '1'
if global then
    local total = tonumber(redis.call('HGET', KEYS[1], 'TOTAL') or '0')
    if total >= tonumber(ARGV[2]) then
        return 'GLOBAL_CAPPED'
    end
end
redis.call('HINCRBY', KEYS[1], channel, 1)
if global then
    redis.call('HINCRBY', KEYS[1], 'TOTAL', 1)
end
redis.call('EXPIRE', KEYS[1], tonumber(ARGV[5]))
return 'OK'
