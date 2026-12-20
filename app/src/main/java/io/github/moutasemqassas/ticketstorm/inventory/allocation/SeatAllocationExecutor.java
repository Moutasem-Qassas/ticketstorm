package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import io.github.moutasemqassas.ticketstorm.inventory.AllocationResult;
import io.github.moutasemqassas.ticketstorm.inventory.SaleConfirmed;
import io.github.moutasemqassas.ticketstorm.inventory.SeatAllocationService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.util.List;
import java.util.UUID;

@Component
public class SeatAllocationExecutor {

    private final SeatSaleStrategy saleStrategy;
    private final ApplicationEventPublisher eventPublisher;

    SeatAllocationExecutor(SeatSaleStrategy saleStrategy,
                           ApplicationEventPublisher eventPublisher) {
        this.saleStrategy = saleStrategy;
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
    public AllocationResult tryConfirmSale(UUID eventId, UUID userId, UUID orderId, List<UUID> seatIds) {

        AllocationResult result = saleStrategy.sell(eventId, orderId, seatIds);

        if (result instanceof AllocationResult.Allocated) {
            eventPublisher.publishEvent(
                    new SaleConfirmed(eventId, orderId, userId, seatIds)
            );
        } else {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }

        return result;
    }
}
