
-- Converts confirmed seat holds into sold markers atomically.
--
-- KEYS[1]       user-holds:{eventId}:{userId}   sorted set: seatId -> expiresAt
-- KEYS[2]       hold-expiry:{eventId}           sorted set: seatId -> expiresAt
-- KEYS[3]       sold-seats:{eventId}            set: seatId
-- KEYS[4..]     hold:{eventId}:{seatId}         string: holdId, with TTL
--
-- ARGV[1]       holdId
-- ARGV[2]       soldTtlMillis
-- ARGV[3..]     seatIds, in the same order as KEYS[4..]
--
-- Returns:
--   integer count of seats whose sold markers were added

local seatCount = #KEYS - 3
if seatCount < 1 or #ARGV - 2 ~= seatCount then
  return redis.error_reply('confirm-holds: KEYS and ARGV seat counts do not match')
end

local expectedHoldId = ARGV[1]
local soldTtl        = tonumber(ARGV[2])
local converted      = 0

for i = 4, #KEYS do
  local seatId = ARGV[i - 1]

  redis.call('SADD', KEYS[3], seatId)
  converted = converted + 1

  local currentHoldId = redis.call('GET', KEYS[i])
  if currentHoldId == expectedHoldId then
    redis.call('ZREM', KEYS[1], seatId)
    redis.call('ZREM', KEYS[2], seatId)
    redis.call('DEL', KEYS[i])
  end
end

local current = redis.call('PTTL', KEYS[3])
if current < soldTtl then
  redis.call('PEXPIRE', KEYS[3], soldTtl)
end

return converted
