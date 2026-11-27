-- Atomic participation check + deduction (docs/design/01-architecture.md section 3.2, ADR-0002).
-- Runs as the local transaction of the MKT_CAMPAIGN_PARTICIPATED half message. Rejections change nothing.
--
-- KEYS[1] meta            KEYS[2] stock of the drawn prize (placeholder key for MISS)
-- KEYS[3] budget (cents)  KEYS[4] user-total   KEYS[5] user-daily   KEYS[6] journal   KEYS[7] journal-idx
-- ARGV[1] userId          ARGV[2] now (epoch ms)   ARGV[3] participationId   ARGV[4] prizeId ('0' = MISS)
-- ARGV[5] cost in cents   ARGV[6] bizDate (yyyy-MM-dd)   ARGV[7] user-daily TTL seconds
-- ARGV[8] idempotency key ARGV[9] play type
--
-- Returns {code, seq, prizeId, dailyCount}; code is OK, NOT_ACTIVE, TOTAL_LIMIT, DAILY_LIMIT, SOLD_OUT or
-- BUDGET_EXHAUSTED. For lotteries an out-of-stock or over-budget prize turns into a MISS (PRD 6.5 rule 2).
local meta = redis.call('HMGET', KEYS[1], 'status', 'startAt', 'endAt', 'limitTotal', 'limitDaily', 'hasBudget')
local status = meta[1]
if not status then
    return {'NOT_ACTIVE', 0, '0', 0}
end
local now = tonumber(ARGV[2])
if not ((status == 'RUNNING' or status == 'PUBLISHED')
        and now >= tonumber(meta[2]) and now < tonumber(meta[3])) then
    return {'NOT_ACTIVE', 0, '0', 0}
end

local userId = ARGV[1]
local total = tonumber(redis.call('HGET', KEYS[4], userId) or '0')
if total >= tonumber(meta[4]) then
    return {'TOTAL_LIMIT', total, '0', 0}
end
local limitDaily = tonumber(meta[5])
local daily = tonumber(redis.call('HGET', KEYS[5], userId) or '0')
if limitDaily > 0 and daily >= limitDaily then
    return {'DAILY_LIMIT', total, '0', daily}
end

local prizeId = ARGV[4]
local cost = tonumber(ARGV[5])
local lottery = ARGV[9] == 'LOTTERY'
local hasBudget = meta[6] == '1'
if prizeId ~= '0' then
    local stock = tonumber(redis.call('GET', KEYS[2]) or '0')
    if stock <= 0 then
        if not lottery then
            return {'SOLD_OUT', total, '0', daily}
        end
        prizeId = '0'
    elseif hasBudget and tonumber(redis.call('GET', KEYS[3]) or '0') < cost then
        if not lottery then
            return {'BUDGET_EXHAUSTED', total, '0', daily}
        end
        prizeId = '0'
    end
end

if prizeId == '0' then
    cost = 0
else
    redis.call('DECR', KEYS[2])
    if hasBudget then
        redis.call('DECRBY', KEYS[3], cost)
    end
end

local seq = redis.call('HINCRBY', KEYS[4], userId, 1)
local newDaily = redis.call('HINCRBY', KEYS[5], userId, 1)
redis.call('EXPIRE', KEYS[5], tonumber(ARGV[7]))
local journal = userId .. '|' .. prizeId .. '|' .. seq .. '|' .. cost .. '|' .. ARGV[6] .. '|' .. ARGV[2]
        .. '|' .. ARGV[8] .. '|' .. ARGV[9]
redis.call('HSET', KEYS[6], ARGV[3], journal)
redis.call('ZADD', KEYS[7], ARGV[2], ARGV[3])

-- keys created here expire together with the campaign meta (endAt + 7 days)
local expireAt = redis.call('PEXPIRETIME', KEYS[1])
if expireAt > 0 then
    for _, key in ipairs({KEYS[4], KEYS[6], KEYS[7]}) do
        if redis.call('PTTL', key) == -1 then
            redis.call('PEXPIREAT', key, expireAt)
        end
    end
end
return {'OK', seq, prizeId, newDaily}
