-- Moves the end time of a preheated campaign (PRD CMP-012) and the expiry of its keys.
-- KEYS[1] meta   KEYS[2..] other campaign keys (stock, budget, user-total, journal, journal-idx)
-- ARGV[1] new endAt (epoch ms)   ARGV[2] new expire-at (epoch ms)
-- Returns 1 when the campaign is preheated, 0 otherwise.
if redis.call('EXISTS', KEYS[1]) == 0 then
    return 0
end
redis.call('HSET', KEYS[1], 'endAt', ARGV[1])
for i = 1, #KEYS do
    if redis.call('EXISTS', KEYS[i]) == 1 then
        redis.call('PEXPIREAT', KEYS[i], tonumber(ARGV[2]))
    end
end
return 1
