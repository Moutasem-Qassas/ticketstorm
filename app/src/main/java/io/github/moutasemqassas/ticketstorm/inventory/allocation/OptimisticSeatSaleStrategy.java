package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeat;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatAllocationRepository;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

final class OptimisticSeatSaleStrategy extends AbstractJpaSeatSaleStrategy {

    OptimisticSeatSaleStrategy(InventorySeatRepository inventorySeatRepository,
                               InventorySeatAllocationRepository allocationRepository)
    {
        super(inventorySeatRepository, allocationRepository);
    }

    @Override
    protected List<InventorySeat> loadSeats(UUID eventId, Collection<UUID> seatIds) {
        return seatRepository.findAllForOptimisticSale(eventId, seatIds);
    }

}
