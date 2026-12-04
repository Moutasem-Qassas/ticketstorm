package io.github.moutasemqassas.ticketstorm.catalog;

import java.util.List;
import java.util.UUID;

public record EventPublished(
        UUID eventId,
        List<UUID> seatIds
) {
    public EventPublished{
        seatIds = List.copyOf(seatIds);
    }
}
