package io.github.moutasemqassas.ticketstorm.inventory.hold;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "ticketstorm.hold")
public record HoldProperties(
        Duration ttl,
        int maxSeatsPerUser,
        Duration soldTtl
) {
    public HoldProperties {
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("ticketstorm.hold.ttl must be positive: " + ttl);
        }
        if (maxSeatsPerUser <= 0) {
            throw new IllegalArgumentException("ticketstorm.hold.max-seats-per-user must be positive: " + maxSeatsPerUser);
        }
        if (soldTtl == null || soldTtl.isNegative() || soldTtl.isZero()) {
            throw new IllegalArgumentException("ticketstorm.hold.sold-ttl must be positive: " + soldTtl);
        }
    }
}
