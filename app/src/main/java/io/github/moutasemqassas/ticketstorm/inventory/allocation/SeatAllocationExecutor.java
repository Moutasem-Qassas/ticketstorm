package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import io.github.moutasemqassas.ticketstorm.inventory.AllocationResult;
import io.github.moutasemqassas.ticketstorm.inventory.SaleConfirmed;
import io.github.moutasemqassas.ticketstorm.inventory.SeatAllocationService;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeat;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatAllocation;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatAllocationRepository;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatStatus;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Component
public class SeatAllocationExecutor {

    private final SeatLockingStrategy lockingStrategy;
    private final InventorySeatAllocationRepository allocationRepository;
    private final ApplicationEventPublisher eventPublisher;

    SeatAllocationExecutor(SeatLockingStrategy lockingStrategy,
                           InventorySeatAllocationRepository allocationRepository,
                           ApplicationEventPublisher eventPublisher) {
        this.lockingStrategy = lockingStrategy;
        this.allocationRepository = allocationRepository;
        this.eventPublisher = eventPublisher;
    }

    /**
     * Isolates each attempt in its own transaction so optimistic retries start with a fresh
     * persistence context and DB snapshot, and {@link SaleConfirmed} commits atomically before
     * Redis holds are released. With {@code REQUIRED}, joining an outer transaction would mark it
     * rollback-only on the first conflict—breaking retries, losing the caller's work, and
     * triggering {@code UnexpectedRollbackException}.
     *
     * <p>Cost: opens a separate DB connection and commit per attempt. Keep
     * {@link SeatAllocationService#confirmSale} non-transactional so a caller never holds two
     * pool connections at once.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AllocationResult tryConfirmSale(UUID eventId,UUID userId, UUID orderId, List<UUID> seatIds) {
        List<InventorySeat> seats = lockingStrategy.loadSeats(eventId, seatIds);

        if (seats.size() != seatIds.size()) {
            throw new IllegalArgumentException(
                    "Requested %d seats for event %s, but found %d".formatted(seatIds.size(), eventId, seats.size())
            );
        }

        List<UUID> unavailableSeatIds = seats.stream()
                .filter(s -> s.getStatus() != InventorySeatStatus.AVAILABLE)
                .map(InventorySeat::getSeatId)
                .toList();

        if (!unavailableSeatIds.isEmpty()) {
            return new AllocationResult.SeatsUnavailable(unavailableSeatIds);
        }


        List<InventorySeatAllocation> allocations = new ArrayList<>(seats.size());
        for (InventorySeat seat : seats) {
            allocations.add(seat.sell(orderId));
        }

        List<InventorySeatAllocation> saved = allocationRepository.saveAll(allocations);
        eventPublisher.publishEvent(new SaleConfirmed(eventId, orderId, userId, seatIds));

        List<UUID> allocationIds = saved.stream()
                .map(InventorySeatAllocation::getId)
                .toList();

        return new AllocationResult.Allocated(allocationIds);
    }
}
