package io.github.moutasemqassas.ticketstorm.inventory.hold;

import io.github.moutasemqassas.ticketstorm.inventory.ClaimResult;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

@Component
public class RedisHoldStore {

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<List> claimHoldsScript;
    private final DefaultRedisScript<Long> releaseScript;
    private final DefaultRedisScript<Long> confirmHoldsScript;
    private final DefaultRedisScript<Long> ackExpiredHoldsScript;
    private final DefaultRedisScript<List> sweepExpiredHoldsScript;


    RedisHoldStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.claimHoldsScript = loadScript("redis/claim-holds.lua", List.class);
        this.releaseScript = loadScript("redis/release-holds.lua", Long.class);
        this.confirmHoldsScript = loadScript("redis/confirm-holds.lua", Long.class);
        this.ackExpiredHoldsScript = loadScript("redis/ack-expired-holds.lua", Long.class);
        this.sweepExpiredHoldsScript = loadScript("redis/sweep-expired-holds.lua", List.class);
    }

    public ClaimResult claim(UUID eventId, UUID userId, List<UUID> seatIds, UUID holdId, Duration ttl, int limit) {

        // KEYS[1] = user-holds:{eventId}:{userId}
        // KEYS[2] = hold-expiry:{eventId}
        // KEYS[3] = sold-seats:{eventId}
        // KEYS[4..] = hold:{eventId}:{seatId}

        List<String> keys = new ArrayList<>(seatIds.size() + 3);
        keys.add(HoldKeys.userHolds(eventId, userId));
        keys.add(HoldKeys.holdExpiry(eventId));
        keys.add(HoldKeys.soldSeats(eventId));

        for (UUID seatId : seatIds) {
            keys.add(HoldKeys.seatHold(eventId, seatId));
        }

        // ARGV[1] = holdId
        // ARGV[2] = ttlMillis
        // ARGV[3] = limit
        // ARGV[4..] = seatIds (exact same order as KEYS[3..])

        String[] args = new String[seatIds.size() + 3];
        args[0] = holdId.toString();
        args[1] = String.valueOf(ttl.toMillis());
        args[2] = String.valueOf(limit);
        for (int i = 0; i < seatIds.size(); i++) {
            args[i + 3] = seatIds.get(i).toString();
        }


        @SuppressWarnings("unchecked")
        List<Object> rawResult = (List<Object>) redisTemplate.execute(claimHoldsScript, keys, args);

        return mapResult(rawResult);
    }

    public int release(UUID eventId, UUID userId, List<UUID> seatIds, UUID holdId) {
        List<String> keys = new ArrayList<>(seatIds.size() + 2);
        keys.add(HoldKeys.userHolds(eventId, userId));
        keys.add(HoldKeys.holdExpiry(eventId));
        for (UUID seatId : seatIds) {
            keys.add(HoldKeys.seatHold(eventId, seatId));
        }

        String[] args = new String[seatIds.size() + 1];
        args[0] = holdId.toString();
        for (int i = 0; i < seatIds.size(); i++) {
            args[i + 1] = seatIds.get(i).toString();
        }

        Long released = redisTemplate.execute(releaseScript, keys, args);
        return released != null ? released.intValue() : 0;
    }

    public int confirm(UUID eventId, UUID userId, List<UUID> seatIds, UUID holdId, Duration soldTtl){
        /*
        KEYS[1] = user-holds:{eventId}:{userId}
        KEYS[2] = hold-expiry:{eventId}
        KEYS[3] = sold-seats:{eventId}
        KEYS[4..] = hold:{eventId}:{seatId}
         */

        List<String> keys = new ArrayList<>(seatIds.size() + 3);
        keys.add(HoldKeys.userHolds(eventId, userId));
        keys.add(HoldKeys.holdExpiry(eventId));
        keys.add(HoldKeys.soldSeats(eventId));

        for (UUID seatId : seatIds) {
            keys.add(HoldKeys.seatHold(eventId, seatId));
        }

        /*
        ARGV[1] = holdId
        ARGV[2] = soldTtlMillis
        ARGV[3..] = seatIds, in the same order as KEYS[4..]
         */

        String[] args = new String[seatIds.size() + 2];
        args[0] = holdId.toString();
        args[1] = String.valueOf(soldTtl.toMillis());
        for (int i = 0; i < seatIds.size(); i++) {
            args[i + 2] = seatIds.get(i).toString();
        }

        Long converted = redisTemplate.execute(confirmHoldsScript, keys, args);
        return converted != null ? converted.intValue() : 0;

    }

    List<ExpiredHold> claimExpired(UUID eventId, Duration lease, int maxPerCall) {
        if (maxPerCall <= 0) {
            throw new IllegalArgumentException("maxPerCall must be positive: " + maxPerCall);
        }
        if (lease == null || lease.isNegative() || lease.isZero()) {
            throw new IllegalArgumentException("lease must be positive: " + lease);
        }

        /*
        KEYS[1] = hold-expiry:{eventId}
        KEYS[2] = hold-expiry-processing:{eventId}
         */

        List<String> keys = List.of(HoldKeys.holdExpiry(eventId), HoldKeys.holdExpiryProcessing(eventId));

        /*
        ARGV[1] = lease in millis
        ARGV[2] = maxPerCall
         */

        String[] args = new String[2];
        args[0] = String.valueOf(lease.toMillis());
        args[1] = String.valueOf(maxPerCall);

        @SuppressWarnings("unchecked")
        List<Object> rawResult = (List<Object>) redisTemplate.execute(sweepExpiredHoldsScript, keys, args);

        return mapExpiredHolds(rawResult);
    }

    int acknowledge(UUID eventId, List<ExpiredHold> claimed) {
        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }
        List<String> keys = List.of(HoldKeys.holdExpiryProcessing(eventId));

        /*
        ARGV[1..]     seatId, leaseDeadline, seatId, leaseDeadline, ...
         */

        String[] args = new String[claimed.size() * 2];
        for (int i = 0; i < claimed.size(); i++) {
            args[i * 2] = claimed.get(i).seatId().toString();
            args[i * 2 + 1] = String.valueOf(claimed.get(i).leaseDeadlineMillis());
        }

        Long acknowledged = redisTemplate.execute(ackExpiredHoldsScript, keys, args);

        return acknowledged != null ? acknowledged.intValue() : 0;
    }

    private static List<ExpiredHold> mapExpiredHolds(List<Object> raw) {
        if (raw == null || raw.size() % 2 != 0) {
            throw new IllegalStateException("Unexpected Redis sweep reply: " + raw);
        }

        List<ExpiredHold> holds = new ArrayList<>(raw.size() / 2);
        for (int i = 0; i < raw.size(); i += 2) {
            UUID seatId = UUID.fromString(raw.get(i).toString());
            long leaseDeadlineMillis = Long.parseLong(raw.get(i + 1).toString());
            holds.add(new ExpiredHold(seatId, leaseDeadlineMillis));
        }
        return holds;
    }

    private static ClaimResult mapResult(List<Object> raw) {
        if (raw == null || raw.size() < 2) {
            throw new IllegalStateException("Unexpected Redis Lua script reply: " + raw);
        }

        String status = raw.get(0).toString();
        return switch (status) {
            case "OK" -> {
                UUID claimedHoldId = UUID.fromString(raw.get(1).toString());
                long expiresAtMillis = Long.parseLong(raw.get(2).toString());
                yield new ClaimResult.Claimed(claimedHoldId, Instant.ofEpochMilli(expiresAtMillis));
            }
            case "TAKEN" -> new ClaimResult.SeatTaken(UUID.fromString(raw.get(1).toString()));
            case "LIMIT" -> new ClaimResult.LimitExceeded(Integer.parseInt(raw.get(1).toString()));
            case "SOLD" -> new ClaimResult.SeatSold(UUID.fromString(raw.get(1).toString()));
            default -> throw new IllegalStateException("Unknown Lua claim status: " + status);
        };
    }

    public boolean holdsAll(UUID eventId, UUID userId,UUID holdId, List<UUID> seatIds) {
        List<String> holdKeys = seatIds.stream().map(seatId ->HoldKeys.seatHold(eventId,seatId)).toList();

        List<String> holdValues = redisTemplate.opsForValue().multiGet(holdKeys);
        if (holdValues == null || holdValues.size() != seatIds.size()) {
            return false;
        }
        String expected = holdId.toString();

        for (UUID seatId : seatIds) {
            Double score = redisTemplate.opsForZSet().score(HoldKeys.userHolds(eventId, userId), seatId.toString());
            if (score == null || score <= Instant.now().getEpochSecond()) {
                return false;
            }
        }
        return holdValues.stream().allMatch(expected::equals);
    }

    private static <T> DefaultRedisScript<T> loadScript(String path, Class<T> resultType) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return new DefaultRedisScript<>(text, resultType);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load Redis script " + path, e);
        }
    }
}
