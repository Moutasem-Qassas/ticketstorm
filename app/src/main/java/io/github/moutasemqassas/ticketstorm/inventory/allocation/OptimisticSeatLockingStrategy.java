package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeat;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatRepository;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

final class OptimisticSeatLockingStrategy implements SeatLockingStrategy{

    private final InventorySeatRepository inventorySeatRepository;
    private final int maxAttempts;
    private final Duration baseBackoff;

    OptimisticSeatLockingStrategy(InventorySeatRepository inventorySeatRepository, int maxAttempts, Duration baseBackoff) {
        this.inventorySeatRepository = inventorySeatRepository;
        this.maxAttempts = maxAttempts;
        this.baseBackoff = baseBackoff;
    }

    @Override
    public List<InventorySeat> loadSeats(UUID eventId, Collection<UUID> seatIds) {
        return inventorySeatRepository.findAllForOptimisticSale(eventId, seatIds);
    }

    @Override
    public int maxAttempts() {
        return maxAttempts;
    }

    @Override
    public Duration baseBackoff() {
        return baseBackoff;
    }
}
