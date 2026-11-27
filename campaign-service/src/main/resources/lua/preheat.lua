-- Loads a campaign into Redis (docs/design/05-redis-keys.md section 1).
-- Meta is replaced; stock and budget are only written when absent, so re-running a preheat never restores
-- quantities that participation already consumed. Every key gets the same absolute expiry (endAt + 7 days).
--
-- KEYS[1]            meta hash
-- KEYS[2]            budget (cents)
-- KEYS[3 .. 2+n]     stock per prize
-- ARGV[1]            expire-at, epoch millis
-- ARGV[2]            budget in cents, '' when the campaign has no budget
-- ARGV[3]            n = number of prizes
-- ARGV[4 .. 3+n]     stock total per prize (same order as the stock keys)
-- ARGV[4+n .. ]      meta field/value pairs
local expireAt = tonumber(ARGV[1])
local n = tonumber(ARGV[3])

redis.call('DEL', KEYS[1])
local fields = {}
for i = 4 + n, #ARGV do
    fields[#fields + 1] = ARGV[i]
end
redis.call('HSET', KEYS[1], unpack(fields))
redis.call('PEXPIREAT', KEYS[1], expireAt)

if ARGV[2] ~= '' then
    redis.call('SET', KEYS[2], ARGV[2], 'NX')
    redis.call('PEXPIREAT', KEYS[2], expireAt)
end

for i = 1, n do
    redis.call('SET', KEYS[2 + i], ARGV[3 + i], 'NX')
    redis.call('PEXPIREAT', KEYS[2 + i], expireAt)
end
return 1
