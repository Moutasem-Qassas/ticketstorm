package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeat;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SeatLockingStrategy {

    List<InventorySeat> loadSeats(UUID eventId, Collection<UUID> seatIds);

    int maxAttempts();

    Duration baseBackoff();
}
