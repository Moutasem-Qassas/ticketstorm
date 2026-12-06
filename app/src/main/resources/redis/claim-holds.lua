-- Claims seat holds atomically: all seats or none
--
-- KEYS[1]       user-holds:{eventId}:{userId}   sorted set: seatId -> expiresAt
-- KEYS[2]       hold-expiry:{eventId}           sorted set: seatId -> expiresAt
-- KEYS[3..]     hold:{eventId}:{seatId}         string: holdId, with TTL
--
-- ARGV[1]       holdId
-- ARGV[2]       ttlMillis
-- ARGV[3]       limit (max live held seats per user per event)
-- ARGV[4..]     seatIds, in the same order as KEYS[3..]
--
-- Returns:
--   { 'OK', holdId, expiresAt }
--   { 'TAKEN', seatId }        a requested seat is already held
--   { 'LIMIT', remaining }     the request would exceed the per-user limit

local seatCount = #KEYS - 2
if seatCount < 1 or #ARGV - 3 ~= seatCount then
  return redis.error_reply('claim-holds: KEYS and ARGV seat counts do not match')
end

local holdId = ARGV[1]
local ttl    = tonumber(ARGV[2])
local limit  = tonumber(ARGV[3])

local t         = redis.call('TIME')
local now       = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
local expiresAt = now + ttl

-- Cleanup: the user's limit counts only live holds
redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now)

-- Check 1: every seat must be free
for i = 3, #KEYS do
  if redis.call('EXISTS', KEYS[i]) == 1 then
    return { 'TAKEN', ARGV[i + 1] }
  end
end

-- Check 2: the per-user limit
local live = redis.call('ZCARD', KEYS[1])
if live + seatCount > limit then
  return { 'LIMIT', limit - live }
end

-- Write
for i = 3, #KEYS do
  local seatId = ARGV[i + 1]
  redis.call('SET', KEYS[i], holdId, 'PX', ttl)
  redis.call('ZADD', KEYS[1], expiresAt, seatId)
  redis.call('ZADD', KEYS[2], expiresAt, seatId)
end

-- Every key must expire (noeviction)
local function keepAliveAtLeast(key, millis)
  local current = redis.call('PTTL', key)
  if current < millis then
    redis.call('PEXPIRE', key, millis)
  end
end
keepAliveAtLeast(KEYS[1], ttl)
keepAliveAtLeast(KEYS[2], ttl)

return { 'OK', holdId, expiresAt }