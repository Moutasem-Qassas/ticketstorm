package io.github.moutasemqassas.ticketstorm.inventory.hold;

import io.github.moutasemqassas.ticketstorm.TestcontainersConfiguration;
import io.github.moutasemqassas.ticketstorm.inventory.ClaimResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.modulith.test.ApplicationModuleTest;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

@ApplicationModuleTest
@Import(TestcontainersConfiguration.class)
class RedisHoldStoreConfirmTest {

    @Autowired
    private RedisHoldStore holdStore;
    @Autowired
    private StringRedisTemplate redisTemplate;

    private UUID eventId;
    private UUID userId;
    private List<UUID> seatIds;
    private UUID holdId;

    @BeforeEach
    void freshIds() {
        eventId = UUID.randomUUID();
        userId = UUID.randomUUID();
        seatIds = List.of(UUID.randomUUID());
        holdId = UUID.randomUUID();
    }

    @Test
    void confirm_marksSeatSold_evenWhenHoldHasExpired(){
        ClaimResult claimResult = holdStore.claim(eventId,userId, seatIds, holdId, Duration.ofMillis(200), 4);

        assertInstanceOf(ClaimResult.Claimed.class, claimResult);

        String holdKey = HoldKeys.seatHold(eventId,seatIds.getFirst());
        String soldSeatKey = HoldKeys.soldSeats(eventId);

        await().atMost(Duration.ofSeconds(2)).until(() -> Boolean.FALSE.equals(redisTemplate.hasKey(holdKey)));

        holdStore.confirm(eventId, userId, seatIds, holdId, Duration.ofHours(24));

        assertThat(redisTemplate.opsForSet().isMember(soldSeatKey,seatIds.getFirst().toString())).isTrue();
    }

    @Test
    void confirm_onForeignHoldId_marksTheSeatSoldButLeavesTheOriginalHoldUntouched(){
        ClaimResult claimResult = holdStore.claim(eventId,userId, seatIds, holdId, Duration.ofMinutes(5), 4);

        assertInstanceOf(ClaimResult.Claimed.class, claimResult);

        String userHolds = HoldKeys.userHolds(eventId,userId);
        String soldSeatKey = HoldKeys.soldSeats(eventId);
        String holdKey = HoldKeys.seatHold(eventId, seatIds.getFirst());
        String holdExpiry = HoldKeys.holdExpiry(eventId);

        UUID foreignHoldId = UUID.randomUUID();
        UUID secondUserId = UUID.randomUUID();

        holdStore.confirm(eventId, secondUserId, seatIds, foreignHoldId, Duration.ofHours(24));

        Long ttlSeconds = redisTemplate.getExpire(HoldKeys.soldSeats(eventId));

        assertThat(ttlSeconds).isPositive().isLessThanOrEqualTo(Duration.ofHours(24).toSeconds());
        assertThat(redisTemplate.opsForSet().isMember(soldSeatKey,seatIds.getFirst().toString())).isTrue();

        assertThat(redisTemplate.opsForZSet().score(userHolds, seatIds.getFirst().toString())).isNotNull();
        assertThat(redisTemplate.opsForValue().get(holdKey)).isEqualTo(holdId.toString());
        assertThat(redisTemplate.opsForZSet().score(holdExpiry, seatIds.getFirst().toString())).isNotNull();
    }



}
