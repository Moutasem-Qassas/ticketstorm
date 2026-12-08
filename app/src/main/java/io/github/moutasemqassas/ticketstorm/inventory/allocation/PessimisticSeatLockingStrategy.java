package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeat;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatRepository;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

final class PessimisticSeatLockingStrategy implements SeatLockingStrategy {

    private final InventorySeatRepository inventorySeatRepository;

    PessimisticSeatLockingStrategy(InventorySeatRepository inventorySeatRepository) {
        this.inventorySeatRepository = inventorySeatRepository;
    }


    @Override
    public List<InventorySeat> loadSeats(UUID eventId, Collection<UUID> seatIds) {
        return inventorySeatRepository.findAllForPessimisticSale(eventId, seatIds);
    }

    @Override
    public int maxAttempts() {
        return 1;
    }

    @Override
    public Duration baseBackoff() {
        return Duration.ZERO;
    }
}
