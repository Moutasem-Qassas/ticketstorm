-- Claims seat holds atomically: all seats or none
--
-- KEYS[1]       user-holds:{eventId}:{userId}   sorted set: seatId -> expiresAt
-- KEYS[2]       hold-expiry:{eventId}           sorted set: seatId -> expiresAt
-- KEYS[3]       sold-seats:{eventId}            set: seatId
-- KEYS[4..]     hold:{eventId}:{seatId}         string: holdId, with TTL
--
-- ARGV[1]       holdId
-- ARGV[2]       ttlMillis
-- ARGV[3]       limit (max live held seats per user per event)
-- ARGV[4..]     seatIds, in the same order as KEYS[4..]
--
-- Returns:
--   { 'OK', holdId, expiresAt }
--   { 'SOLD', seatId }         a requested seat is already sold
--   { 'TAKEN', seatId }        a requested seat is already held
--   { 'LIMIT', remaining }     the request would exceed the per-user limit

local seatCount = #KEYS - 3
if seatCount < 1 or #ARGV - 3 ~= seatCount then
  return redis.error_reply('claim-holds: KEYS and ARGV seat counts do not match')
end

-- The expiry index must outlive its last hold by more than the longest sweeper outage we
-- tolerate (deploys, crashes); otherwise expiries are lost before the sweeper sees them.
-- A long margin is almost free: the sweeper empties the index, and Redis deletes an empty sorted set.
local safetyMargin = 300000 -- 5 minutes

local holdId = ARGV[1]
local ttl    = tonumber(ARGV[2])
local limit  = tonumber(ARGV[3])

local t         = redis.call('TIME')
local now       = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
local expiresAt = now + ttl

-- Cleanup: the user's limit counts only live holds
redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now)

-- Check 1: no seat may be sold or currently held
for i = 4, #KEYS do
  local seatId = ARGV[i]
  if redis.call('SISMEMBER', KEYS[3], seatId) == 1 then
    return { 'SOLD', seatId }
  end
  if redis.call('EXISTS', KEYS[i]) == 1 then
    return { 'TAKEN', seatId }
  end
end

-- Check 2: the per-user limit
local live = redis.call('ZCARD', KEYS[1])
if live + seatCount > limit then
  return { 'LIMIT', limit - live }
end

-- Write
for i = 4, #KEYS do
  local seatId = ARGV[i]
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
keepAliveAtLeast(KEYS[2], ttl + safetyMargin)

return { 'OK', holdId, expiresAt }
