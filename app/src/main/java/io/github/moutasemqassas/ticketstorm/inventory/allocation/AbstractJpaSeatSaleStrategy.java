package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import io.github.moutasemqassas.ticketstorm.inventory.AllocationResult;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeat;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatAllocation;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatAllocationRepository;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatRepository;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatStatus;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

abstract class AbstractJpaSeatSaleStrategy implements SeatSaleStrategy {

    protected final InventorySeatRepository seatRepository;
    protected final InventorySeatAllocationRepository allocationRepository;

    protected AbstractJpaSeatSaleStrategy(InventorySeatRepository seatRepository,
                                          InventorySeatAllocationRepository allocationRepository) {
        this.seatRepository = seatRepository;
        this.allocationRepository = allocationRepository;
    }

    protected abstract List<InventorySeat> loadSeats(UUID eventId, Collection<UUID> seatIds);

    @Override
    public AllocationResult sell(UUID eventId, UUID orderId, Collection<UUID> seatIds) {
        List<InventorySeat> seats = loadSeats(eventId, seatIds);

        if (seats.size() != seatIds.size()) {
            Set<UUID> foundSeatIds = seats.stream()
                    .map(InventorySeat::getSeatId)
                    .collect(Collectors.toSet());

            List<UUID> missingSeatIds = seatIds.stream()
                    .filter(id -> !foundSeatIds.contains(id))
                    .toList();

            return new AllocationResult.SeatsNotFound(missingSeatIds);
        }

        List<UUID> unavailableSeatIds = seats.stream()
                .filter(seat -> seat.getStatus() != InventorySeatStatus.AVAILABLE)
                .map(InventorySeat::getSeatId)
                .toList();

        if (!unavailableSeatIds.isEmpty()) {
            return new AllocationResult.SeatsUnavailable(unavailableSeatIds);
        }

        List<InventorySeatAllocation> allocations = seats.stream()
                .map(seat -> seat.sell(orderId))
                .toList();

        List<InventorySeatAllocation> savedAllocations =
                allocationRepository.saveAll(allocations);

        List<UUID> allocationIds = savedAllocations.stream()
                .map(InventorySeatAllocation::getId)
                .toList();

        return new AllocationResult.Allocated(allocationIds);
    }
}
