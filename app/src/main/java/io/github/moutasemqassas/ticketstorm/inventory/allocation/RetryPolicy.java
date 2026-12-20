package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import java.time.Duration;
import java.util.Objects;

public record RetryPolicy(int maxAttempts, Duration baseBackoff) {

    public RetryPolicy {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be positive");
        }
        Objects.requireNonNull(baseBackoff, "baseBackoff must not be null");
        if (baseBackoff.isNegative()) {
            throw new IllegalArgumentException("baseBackoff cannot be negative");
        }
    }

    public static RetryPolicy none() {
        return new RetryPolicy(1, Duration.ZERO);
    }
}
