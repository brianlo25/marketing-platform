-- Adds stock to a preheated prize (PRD CMP-011). Never creates the key: a campaign that is not preheated gets
-- the new total from the next preheat.
-- KEYS[1] stock   ARGV[1] delta (> 0)
-- Returns the new remaining stock, or -1 when the key does not exist.
if redis.call('EXISTS', KEYS[1]) == 0 then
    return -1
end
return redis.call('INCRBY', KEYS[1], tonumber(ARGV[1]))
