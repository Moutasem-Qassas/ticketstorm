package io.github.moutasemqassas.ticketstorm.inventory.hold;

import io.github.moutasemqassas.ticketstorm.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.modulith.test.ApplicationModuleTest;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;

@ApplicationModuleTest
@Import(TestcontainersConfiguration.class)
class HoldExpiryIntegrationTest {

    @Autowired
    private RedisHoldStore store;

    @Autowired
    private StringRedisTemplate redisTemplate;

    private UUID eventId;


    @BeforeEach
    void setUp() {
        eventId = UUID.randomUUID();
    }

    @Test
    void noKeys_returnsEmptyList() {
        List<ExpiredHold> result = store.claimExpired(eventId, Duration.ofSeconds(30), 10);

        assertThat(result).isEmpty();
    }

    @Test
    void entryNotYetDue_claimsNothing() {
        UUID seatId = UUID.randomUUID();
        long future = System.currentTimeMillis() + 60_000;

        redisTemplate.opsForZSet().add(HoldKeys.holdExpiry(eventId), seatId.toString(), future);

        List<ExpiredHold> result = store.claimExpired(eventId, Duration.ofSeconds(30), 10);

        assertThat(result).isEmpty();

        assertThat(redisTemplate.opsForZSet().score(HoldKeys.holdExpiry(eventId), seatId.toString()))
                .isEqualTo(future);
    }

    @Test
    void dueEntry_movesItToProcessing() {
        UUID seatId = UUID.randomUUID();
        long past =  System.currentTimeMillis() - 60_000;

        redisTemplate.opsForZSet().add(HoldKeys.holdExpiry(eventId), seatId.toString(), past);

        List<ExpiredHold> result = store.claimExpired(eventId, Duration.ofSeconds(30), 10);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().seatId()).isEqualTo(seatId);

        assertThat(redisTemplate.opsForZSet().score(HoldKeys.holdExpiry(eventId), seatId.toString()))
                .isNull();

        Double processingScore = redisTemplate.opsForZSet().score(HoldKeys.holdExpiryProcessing(eventId), seatId.toString());

        assertThat(processingScore).isNotNull();
        assertThat(processingScore.longValue()).isEqualTo(result.getFirst().leaseDeadlineMillis());
        assertThat(result.getFirst().leaseDeadlineMillis()).isGreaterThan(System.currentTimeMillis());
    }

    @Test
    void moreDueThanLimit_claimsOnlyUpToLimit() {
        List<UUID> seatIds = List.of(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID()
        );

        long past = System.currentTimeMillis() - 60_000;

        for (UUID seatId : seatIds) {
            redisTemplate.opsForZSet().add(
                    HoldKeys.holdExpiry(eventId),
                    seatId.toString(),
                    past
            );
        }

        List<ExpiredHold> result =
                store.claimExpired(eventId, Duration.ofSeconds(30), 2);

        assertThat(result).hasSize(2);

        assertThat(redisTemplate.opsForZSet().zCard(
                HoldKeys.holdExpiry(eventId)
        )).isEqualTo(1L);

        assertThat(redisTemplate.opsForZSet().zCard(
                HoldKeys.holdExpiryProcessing(eventId)
        )).isEqualTo(2L);
    }

    @Test
    void expiredLease_isReclaimedWithNewDeadline() {
        UUID seatId = UUID.randomUUID();
        long pastDeadline = System.currentTimeMillis() - 60_000;

        redisTemplate.opsForZSet().add(
                HoldKeys.holdExpiryProcessing(eventId),
                seatId.toString(),
                pastDeadline
        );

        List<ExpiredHold> result =
                store.claimExpired(eventId, Duration.ofSeconds(30), 10);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().seatId()).isEqualTo(seatId);

        Double newDeadline = redisTemplate.opsForZSet()
                .score(HoldKeys.holdExpiryProcessing(eventId), seatId.toString());

        assertThat(newDeadline).isNotNull();
        assertThat(newDeadline.longValue())
                .isEqualTo(result.getFirst().leaseDeadlineMillis());

        assertThat(result.getFirst().leaseDeadlineMillis())
                .isGreaterThan(pastDeadline);
    }

    @Test
    void activeLease_isNotReclaimed() {
        UUID seatId = UUID.randomUUID();
        long futureDeadline = System.currentTimeMillis() + 60_000;

        redisTemplate.opsForZSet().add(
                HoldKeys.holdExpiryProcessing(eventId),
                seatId.toString(),
                futureDeadline
        );

        List<ExpiredHold> result =
                store.claimExpired(eventId, Duration.ofSeconds(30), 10);

        assertThat(result).isEmpty();

        Double currentDeadline = redisTemplate.opsForZSet()
                .score(HoldKeys.holdExpiryProcessing(eventId), seatId.toString());

        assertThat(currentDeadline).isEqualTo((double) futureDeadline);
    }

    @Test
    void expiredLeasesComeFirstAndCountTowardLimit() {
        UUID expiredLeaseSeat1 = UUID.randomUUID();
        UUID expiredLeaseSeat2 = UUID.randomUUID();

        UUID calendarSeat1 = UUID.randomUUID();
        UUID calendarSeat2 = UUID.randomUUID();

        long past = System.currentTimeMillis() - 60_000;

        // Two expired leases already in the processing set.
        redisTemplate.opsForZSet().add(
                HoldKeys.holdExpiryProcessing(eventId),
                expiredLeaseSeat1.toString(),
                past
        );
        redisTemplate.opsForZSet().add(
                HoldKeys.holdExpiryProcessing(eventId),
                expiredLeaseSeat2.toString(),
                past
        );

        // Two due entries waiting in the calendar set.
        redisTemplate.opsForZSet().add(
                HoldKeys.holdExpiry(eventId),
                calendarSeat1.toString(),
                past
        );
        redisTemplate.opsForZSet().add(
                HoldKeys.holdExpiry(eventId),
                calendarSeat2.toString(),
                past
        );

        List<ExpiredHold> result =
                store.claimExpired(eventId, Duration.ofSeconds(30), 3);

        assertThat(result).hasSize(3);

        List<UUID> claimedSeatIds = result.stream()
                .map(ExpiredHold::seatId)
                .toList();

        assertThat(claimedSeatIds)
                .contains(expiredLeaseSeat1, expiredLeaseSeat2);

        assertThat(claimedSeatIds.stream()
                .filter(id -> id.equals(calendarSeat1) || id.equals(calendarSeat2)))
                .hasSize(1);

        assertThat(redisTemplate.opsForZSet()
                .zCard(HoldKeys.holdExpiry(eventId)))
                .isEqualTo(1L);

        assertThat(redisTemplate.opsForZSet()
                .zCard(HoldKeys.holdExpiryProcessing(eventId)))
                .isEqualTo(3L);
    }

    @Test
    void setsTtlOnProcessingSet() {
        UUID seatId = UUID.randomUUID();
        long past = System.currentTimeMillis() - 60_000;

        redisTemplate.opsForZSet().add(
                HoldKeys.holdExpiry(eventId),
                seatId.toString(),
                past
        );

        store.claimExpired(eventId, Duration.ofSeconds(30), 10);

        Long ttl = redisTemplate.getExpire(
                HoldKeys.holdExpiryProcessing(eventId),
                TimeUnit.MILLISECONDS
        );

        assertThat(ttl).isNotNull();
        assertThat(ttl).isGreaterThan(30_000L);
    }

    @Test
    void nonPositiveMaxPerCall_throws() {
        assertThatIllegalArgumentException()
                .isThrownBy(() ->
                        store.claimExpired(
                                eventId,
                                Duration.ofSeconds(30),
                                0
                        ));

        assertThatIllegalArgumentException()
                .isThrownBy(() ->
                        store.claimExpired(
                                eventId,
                                Duration.ofSeconds(30),
                                -1
                        ));
    }

    @Test
    void nonPositiveLease_throws() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> store.claimExpired(eventId, Duration.ZERO, 10));

        assertThatIllegalArgumentException()
                .isThrownBy(() -> store.claimExpired(eventId, Duration.ofSeconds(-1), 10));
    }

    @Test
    void acknowledge_matchingDeadline_removesEntry() {
        UUID seatId = UUID.randomUUID();
        long deadline = System.currentTimeMillis() + 60_000;
        redisTemplate.opsForZSet().add(HoldKeys.holdExpiryProcessing(eventId), seatId.toString(), deadline);

        int acknowledged = store.acknowledge(eventId, List.of(new ExpiredHold(seatId, deadline)));

        assertThat(acknowledged).isEqualTo(1);
        assertThat(redisTemplate.opsForZSet().score(HoldKeys.holdExpiryProcessing(eventId), seatId.toString()))
                .isNull();
    }

    @Test
    void acknowledge_staleDeadline_keepsNewerClaim() {
        // Instance A claimed the seat with an older lease; instance B re-claimed it with deadline.
        UUID seatId = UUID.randomUUID();
        long deadline = System.currentTimeMillis() + 60_000;
        redisTemplate.opsForZSet().add(HoldKeys.holdExpiryProcessing(eventId), seatId.toString(), deadline);

        int acknowledged = store.acknowledge(eventId, List.of(new ExpiredHold(seatId, deadline - 1)));

        assertThat(acknowledged).isZero();
        assertThat(redisTemplate.opsForZSet().score(HoldKeys.holdExpiryProcessing(eventId), seatId.toString()))
                .isEqualTo((double) deadline);
    }

    @Test
    void acknowledge_mixedBatch_removesOnlyMatching() {
        UUID matchingSeat = UUID.randomUUID();
        UUID staleSeat = UUID.randomUUID();
        long matchingDeadline = System.currentTimeMillis() + 60_000;
        long staleSeatDeadline = matchingDeadline + 1_000;
        redisTemplate.opsForZSet().add(HoldKeys.holdExpiryProcessing(eventId), matchingSeat.toString(), matchingDeadline);
        redisTemplate.opsForZSet().add(HoldKeys.holdExpiryProcessing(eventId), staleSeat.toString(), staleSeatDeadline);

        int acknowledged = store.acknowledge(eventId, List.of(
                new ExpiredHold(matchingSeat, matchingDeadline),
                new ExpiredHold(staleSeat, staleSeatDeadline - 1)
        ));

        assertThat(acknowledged).isEqualTo(1);
        assertThat(redisTemplate.opsForZSet().score(HoldKeys.holdExpiryProcessing(eventId), matchingSeat.toString()))
                .isNull();
        assertThat(redisTemplate.opsForZSet().score(HoldKeys.holdExpiryProcessing(eventId), staleSeat.toString()))
                .isEqualTo((double) staleSeatDeadline);
    }

    @Test
    void acknowledge_emptyList_returnsZero() {
        assertThat(store.acknowledge(eventId, List.of())).isZero();
    }

    @Test
    void claimThenAcknowledge_emptiesProcessing() {
        UUID seatId = UUID.randomUUID();
        long past = System.currentTimeMillis() - 60_000;
        redisTemplate.opsForZSet().add(HoldKeys.holdExpiry(eventId), seatId.toString(), past);

        List<ExpiredHold> claimed = store.claimExpired(eventId, Duration.ofSeconds(30), 10);
        int acknowledged = store.acknowledge(eventId, claimed);

        assertThat(claimed).hasSize(1);
        assertThat(acknowledged).isEqualTo(1);
        assertThat(redisTemplate.hasKey(HoldKeys.holdExpiryProcessing(eventId))).isFalse();
    }
}
