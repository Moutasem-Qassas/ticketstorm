package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeat;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatAllocationRepository;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

final class PessimisticSeatSaleStrategy extends AbstractJpaSeatSaleStrategy {


    PessimisticSeatSaleStrategy(InventorySeatRepository seatRepository,
                                InventorySeatAllocationRepository allocationRepository) {
        super(seatRepository, allocationRepository);
    }


    @Override
    protected List<InventorySeat> loadSeats(UUID eventId, Collection<UUID> seatIds) {
        return seatRepository.findAllForPessimisticSale(eventId, seatIds);
    }
}
