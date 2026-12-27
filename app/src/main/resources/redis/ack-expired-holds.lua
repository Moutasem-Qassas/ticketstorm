-- Acknowledges expired holds whose lease deadlines still match.
--
-- KEYS[1]       hold-expiry-processing:{eventId}   sorted set: seatId -> leaseDeadline
--
-- ARGV[1..]     seatId, leaseDeadline, seatId, leaseDeadline, ...
--
-- Returns:
--   number of entries successfully acknowledged

if #KEYS ~= 1 then
    return redis.error_reply('ERR expected exactly 1 key')
end

if #ARGV == 0 or #ARGV % 2 ~= 0 then
    return redis.error_reply('ERR expected a non-zero even number of arguments')
end

local acknowledged = 0

for i = 1, #ARGV, 2 do
    local seatId = ARGV[i]
    local expectedLease = tonumber(ARGV[i + 1])

    if not expectedLease then
        return redis.error_reply('ERR invalid lease deadline')
    end

    local currentLease = redis.call('ZSCORE', KEYS[1], seatId)

    if currentLease and tonumber(currentLease) == expectedLease then
        redis.call('ZREM', KEYS[1], seatId)
        acknowledged = acknowledged + 1
    end
end

return acknowledged
