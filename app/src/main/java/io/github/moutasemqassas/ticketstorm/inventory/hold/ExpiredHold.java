package io.github.moutasemqassas.ticketstorm.inventory.hold;

import java.util.UUID;

/**
 * A hold expiry claimed by the sweeper. {@code leaseDeadlineMillis} is an opaque token: hand it back
 * unchanged to {@link RedisHoldStore#acknowledge}, which removes the claim only if it still matches.
 */
record ExpiredHold(
        UUID seatId,
        long leaseDeadlineMillis
) {
}
