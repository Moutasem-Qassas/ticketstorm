package io.github.moutasemqassas.ticketstorm.inventory;

import io.github.moutasemqassas.ticketstorm.TestcontainersConfiguration;
import io.github.moutasemqassas.ticketstorm.inventory.hold.HoldProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.modulith.test.ApplicationModuleTest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@ApplicationModuleTest
@Import(TestcontainersConfiguration.class)
class SeatHoldIntegrationTest {

    @Autowired
    private SeatHoldService seatHoldService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private HoldProperties holdProperties;

    private static String seatHoldKey(UUID eventId, UUID seatId) {
        return "hold:{" + eventId + "}:" + seatId;
    }

    private static String userHoldsKey(UUID eventId, UUID userId) {
        return "user-holds:{" + eventId + "}:" + userId;
    }

    private static String holdExpiryKey(UUID eventId) {
        return "hold-expiry:{" + eventId + "}";
    }

    @Test
    void claimFreeSeats_returnsClaimedAndSetsAllThreeKeyTypesWithTtl() {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID seat1 = UUID.randomUUID();
        UUID seat2 = UUID.randomUUID();

        ClaimResult result = seatHoldService.claim(eventId, userId, List.of(seat1, seat2));

        assertThat(result).isInstanceOf(ClaimResult.Claimed.class);
        ClaimResult.Claimed claimed = (ClaimResult.Claimed) result;
        assertThat(claimed.holdId()).isNotNull();

        long maxTtlSeconds = holdProperties.ttl().toSeconds();
        double expectedScore = (double) claimed.expiresAt().toEpochMilli();

        // Verify hold:{eventId}:{seatId} keys & TTLs
        for (UUID seatId : List.of(seat1, seat2)) {
            String seatKey = seatHoldKey(eventId, seatId);
            assertThat(redisTemplate.opsForValue().get(seatKey)).isEqualTo(claimed.holdId().toString());
            assertThat(redisTemplate.getExpire(seatKey))
                    .isNotNull()
                    .isPositive()
                    .isLessThanOrEqualTo(maxTtlSeconds);
        }

        // Verify user-holds:{eventId}:{userId} sorted set, members, scores & TTL
        String userKey = userHoldsKey(eventId, userId);
        assertThat(redisTemplate.opsForZSet().range(userKey, 0, -1))
                .containsExactlyInAnyOrder(seat1.toString(), seat2.toString());
        assertThat(redisTemplate.opsForZSet().score(userKey, seat1.toString()))
                .isEqualTo(expectedScore);
        assertThat(redisTemplate.getExpire(userKey))
                .isNotNull()
                .isPositive()
                .isLessThanOrEqualTo(maxTtlSeconds);

        // Verify hold-expiry:{eventId} sorted set, members, scores & TTL
        String expiryKey = holdExpiryKey(eventId);
        assertThat(redisTemplate.opsForZSet().range(expiryKey, 0, -1))
                .containsExactlyInAnyOrder(seat1.toString(), seat2.toString());
        assertThat(redisTemplate.opsForZSet().score(expiryKey, seat2.toString()))
                .isEqualTo(expectedScore);
        assertThat(redisTemplate.getExpire(expiryKey))
                .isNotNull()
                .isPositive()
                .isLessThanOrEqualTo(maxTtlSeconds);
    }

    @Test
    void claimWithOneSeatAlreadyHeld_returnsSeatTakenAndWritesNothingForOthers() {
        UUID eventId = UUID.randomUUID();
        UUID buyer1 = UUID.randomUUID();
        UUID buyer2 = UUID.randomUUID();
        UUID takenSeat = UUID.randomUUID();
        UUID freeSeat = UUID.randomUUID();

        // Buyer 1 claims takenSeat first
        assertThat(seatHoldService.claim(eventId, buyer1, List.of(takenSeat)))
                .isInstanceOf(ClaimResult.Claimed.class);

        // Buyer 2 tries to claim [freeSeat, takenSeat] atomically
        ClaimResult result = seatHoldService.claim(eventId, buyer2, List.of(freeSeat, takenSeat));

        assertThat(result).isEqualTo(new ClaimResult.SeatTaken(takenSeat));
        // All-or-nothing guarantee across all 3 key types for buyer 2 / freeSeat:
        assertThat(redisTemplate.hasKey(seatHoldKey(eventId, freeSeat))).isFalse();
        assertThat(redisTemplate.hasKey(userHoldsKey(eventId, buyer2))).isFalse();
        assertThat(redisTemplate.opsForZSet().score(holdExpiryKey(eventId), freeSeat.toString())).isNull();
    }

    @Test
    void claimOverUserLimit_returnsLimitExceededWithRemainingAndWritesNothing() {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        int maxSeats = holdProperties.maxSeatsPerUser();

        List<UUID> initialSeats = new ArrayList<>();
        for (int i = 0; i < maxSeats - 1; i++) {
            initialSeats.add(UUID.randomUUID());
        }
        assertThat(seatHoldService.claim(eventId, userId, initialSeats))
                .isInstanceOf(ClaimResult.Claimed.class);

        UUID extraSeat1 = UUID.randomUUID();
        UUID extraSeat2 = UUID.randomUUID();
        ClaimResult result = seatHoldService.claim(eventId, userId, List.of(extraSeat1, extraSeat2));

        assertThat(result).isEqualTo(new ClaimResult.LimitExceeded(1));
        assertThat(redisTemplate.hasKey(seatHoldKey(eventId, extraSeat1))).isFalse();
        assertThat(redisTemplate.hasKey(seatHoldKey(eventId, extraSeat2))).isFalse();
        assertThat(redisTemplate.opsForZSet().zCard(userHoldsKey(eventId, userId)))
                .isEqualTo((long) maxSeats - 1);
        assertThat(redisTemplate.opsForZSet().score(holdExpiryKey(eventId), extraSeat1.toString())).isNull();
    }

    @Test
    void fiftyConcurrentClaimsForSameSeat_yieldsExactlyOneClaimed() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID contestedSeat = UUID.randomUUID();
        int threads = 50;

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        List<ClaimResult> results = new ArrayList<>(threads);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ClaimResult>> futures = new ArrayList<>(threads);

            for (int i = 0; i < threads; i++) {
                UUID userId = UUID.randomUUID();
                Callable<ClaimResult> task = () -> {
                    ready.countDown();
                    startGate.await();
                    return seatHoldService.claim(eventId, userId, List.of(contestedSeat));
                };
                futures.add(executor.submit(task));
            }

            ready.await();
            startGate.countDown();

            for (Future<ClaimResult> future : futures) {
                results.add(future.get());
            }
        }

        long claimedCount = results.stream().filter(ClaimResult.Claimed.class::isInstance).count();
        long takenCount = results.stream().filter(r -> r.equals(new ClaimResult.SeatTaken(contestedSeat))).count();

        assertThat(claimedCount).isEqualTo(1L);
        assertThat(takenCount).isEqualTo(threads - 1L);
        assertThat(redisTemplate.opsForZSet().zCard(holdExpiryKey(eventId))).isEqualTo(1L);
    }

    @Test
    void releaseWithRightHoldId_deletesAllHoldKeysAndRemovesFromSortedSets() {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID seat1 = UUID.randomUUID();
        UUID seat2 = UUID.randomUUID();

        ClaimResult.Claimed claimed = (ClaimResult.Claimed) seatHoldService.claim(
                eventId, userId, List.of(seat1, seat2)
        );

        int released = seatHoldService.release(eventId, userId, List.of(seat1, seat2), claimed.holdId());

        assertThat(released).isEqualTo(2);
        assertThat(redisTemplate.hasKey(seatHoldKey(eventId, seat1))).isFalse();
        assertThat(redisTemplate.hasKey(seatHoldKey(eventId, seat2))).isFalse();
        assertThat(redisTemplate.opsForZSet().zCard(userHoldsKey(eventId, userId))).isZero();
        assertThat(redisTemplate.opsForZSet().zCard(holdExpiryKey(eventId))).isZero();
    }

    @Test
    void releaseWithWrongHoldId_changesNothing() {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID seat1 = UUID.randomUUID();
        UUID seat2 = UUID.randomUUID();

        ClaimResult.Claimed claimed = (ClaimResult.Claimed) seatHoldService.claim(
                eventId, userId, List.of(seat1, seat2)
        );
        UUID wrongHoldId = UUID.randomUUID();

        int released = seatHoldService.release(eventId, userId, List.of(seat1, seat2), wrongHoldId);

        assertThat(released).isZero();
        assertThat(redisTemplate.opsForValue().get(seatHoldKey(eventId, seat1)))
                .isEqualTo(claimed.holdId().toString());
        assertThat(redisTemplate.opsForValue().get(seatHoldKey(eventId, seat2)))
                .isEqualTo(claimed.holdId().toString());
        assertThat(redisTemplate.opsForZSet().zCard(userHoldsKey(eventId, userId))).isEqualTo(2L);
        assertThat(redisTemplate.opsForZSet().zCard(holdExpiryKey(eventId))).isEqualTo(2L);
    }

}
