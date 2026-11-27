-- Updates meta.status only when the campaign is preheated; never creates a meta key without TTL.
-- KEYS[1] meta hash, ARGV[1] status
if redis.call('EXISTS', KEYS[1]) == 1 then
    redis.call('HSET', KEYS[1], 'status', ARGV[1])
    return 1
end
return 0
