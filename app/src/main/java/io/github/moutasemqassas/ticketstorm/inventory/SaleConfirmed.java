package io.github.moutasemqassas.ticketstorm.inventory;

import java.util.List;
import java.util.UUID;

public record SaleConfirmed(
        UUID eventId,
        UUID orderId,
        UUID userId,
        List<UUID> seatIds
) {
}
