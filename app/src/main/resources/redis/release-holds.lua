-- Releases seat holds atomically using compare-and-delete.

-- KEYS[1]       user-holds:{eventId}:{userId}   sorted set: seatId -> expiresAt
-- KEYS[2]       hold-expiry:{eventId}           sorted set: seatId -> expiresAt
-- KEYS[3..]     hold:{eventId}:{seatId}         string: holdId, with TTL
--
-- ARGV[1]       holdId
-- ARGV[2..]     seatIds, in the same order as KEYS[3..]
--
-- Returns:
--   integer count of seats actually released

local seatCount = #KEYS - 2
if seatCount < 1 or #ARGV - 1 ~= seatCount then
    return redis.error_reply('release-holds: KEYS and ARGV seat counts do not match')

end

local expectedHoldId = ARGV[1]
local released = 0

for i = 3, #KEYS do
    local currentHoldId = redis.call('GET', KEYS[i])
    if currentHoldId == expectedHoldId then
        local seatId = ARGV[i - 1]
         redis.call('ZREM', KEYS[1], seatId)
         redis.call('ZREM', KEYS[2], seatId)
         redis.call('DEL', KEYS[i])
         released = released + 1
    end
end

return released