package io.github.moutasemqassas.ticketstorm.inventory.hold;

import io.github.moutasemqassas.ticketstorm.TestcontainersConfiguration;
import io.github.moutasemqassas.ticketstorm.inventory.ClaimResult;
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

@ApplicationModuleTest
@Import(TestcontainersConfiguration.class)
class RedisHoldStoreExpiryTest {

    @Autowired
    private RedisHoldStore holdStore;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Test
    void expiredHolds_areCleanedUpFromLiveUserSetAndDoNotCountTowardLimit() {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        int limit = 2;

        UUID seatA = UUID.randomUUID();
        UUID seatB = UUID.randomUUID();
        UUID seatC = UUID.randomUUID();

        ClaimResult claimA = holdStore.claim(
                eventId, userId, List.of(seatA), UUID.randomUUID(), Duration.ofMinutes(1), limit
        );
        assertThat(claimA).isInstanceOf(ClaimResult.Claimed.class);

        ClaimResult claimB = holdStore.claim(
                eventId, userId, List.of(seatB), UUID.randomUUID(), Duration.ofMillis(200), limit
        );
        assertThat(claimB).isInstanceOf(ClaimResult.Claimed.class);

        String seatBKey = HoldKeys.seatHold(eventId, seatB);
        await().atMost(Duration.ofSeconds(2))
                .pollInterval(Duration.ofMillis(25))
                .until(() -> Boolean.FALSE.equals(redisTemplate.hasKey(seatBKey)));

        ClaimResult claimC = holdStore.claim(
                eventId, userId, List.of(seatC), UUID.randomUUID(), Duration.ofMinutes(1), limit
        );
        assertThat(claimC).isInstanceOf(ClaimResult.Claimed.class);
        assertThat(redisTemplate.opsForZSet().range(HoldKeys.userHolds(eventId, userId), 0, -1))
                .containsExactlyInAnyOrder(seatA.toString(), seatC.toString());
    }
}
