-- Claims due hold expiries for one event: re-claims entries whose lease ran out (an instance
-- crashed before acknowledging), then moves due entries from the expiry index into the processing set.
--
-- KEYS[1]       hold-expiry:{eventId}                      sorted set: seatId -> expiresAt
-- KEYS[2]       hold-expiry-processing:{eventId}           sorted set: seatId -> lease
--
-- ARGV[1]       leaseMillis
-- ARGV[2]       maxPerCall
--
-- Returns:
--   flat list: seatId, leaseDeadline , seatId, leaseDeadline, ....

if #KEYS ~= 2 then
    return redis.error_reply('ERR expected exactly 2 keys')
end

if #ARGV ~= 2 then
    return redis.error_reply('ERR expected exactly 2 arguments')
end

local safetyMargin = 300000 -- 5 minutes

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local limit = tonumber(ARGV[2])
local leaseLength = tonumber(ARGV[1])
local leaseDeadline = now + leaseLength

local dead = redis.call('ZRANGEBYSCORE', KEYS[2], '-inf', now, 'LIMIT', 0, limit)

local claimed = {}
for i = 1, #dead do
    redis.call('ZADD', KEYS[2], leaseDeadline, dead[i])
    table.insert(claimed, dead[i])
    table.insert(claimed, leaseDeadline)
end

local remaining = limit - #dead

if remaining > 0 then
    local expired = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', now, 'LIMIT', 0, remaining)

    for i = 1, #expired do
        redis.call('ZREM', KEYS[1], expired[i])
        redis.call('ZADD', KEYS[2], leaseDeadline, expired[i])
        table.insert(claimed, expired[i])
        table.insert(claimed, leaseDeadline)

    end
end

local function keepAliveAtLeast(key, millis)
    local current = redis.call('PTTL', key)
    if current < millis then
        redis.call('PEXPIRE', key, millis)
    end
end

if #claimed > 0 then
    keepAliveAtLeast(KEYS[2], leaseLength + safetyMargin)
end

return claimed