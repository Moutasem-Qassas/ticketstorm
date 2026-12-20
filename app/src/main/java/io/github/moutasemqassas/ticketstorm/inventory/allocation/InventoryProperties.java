package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Objects;

@ConfigurationProperties(prefix = "ticketstorm.inventory")
public record InventoryProperties(
        LockingMode lockingMode,
        int maxAttempts,
        Duration baseBackoff
) {
    public enum LockingMode {
        PESSIMISTIC,
        OPTIMISTIC,
        CONDITIONAL
    }

    public InventoryProperties{
        Objects.requireNonNull(lockingMode, "ticketstorm.inventory.locking-mode must not be null");
        if (maxAttempts < 1){
            throw new IllegalArgumentException(
                    "ticketstorm.inventory.max-attempts must be at least 1, got " + maxAttempts);
        }
        if (baseBackoff == null || baseBackoff.isNegative()) {
            throw new IllegalArgumentException(
                    "ticketstorm.inventory.base-backoff must not be null or negative, got: " + baseBackoff
            );
        }
    }
}
