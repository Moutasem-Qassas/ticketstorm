package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import io.github.moutasemqassas.ticketstorm.inventory.AllocationResult;

import java.util.Collection;
import java.util.UUID;

/**
 * Sells the given seats for one order, inside the caller's transaction.
 *
 * <p>Business outcomes (sold, seats unavailable, seats not found) are returned, never thrown.
 * If the result is not {@link AllocationResult.Allocated}, the caller rolls the transaction back,
 * so a strategy may write before it knows the outcome.
 *
 * <p>Infrastructure failures are thrown as Spring {@code DataAccessException}s; a lock wait that
 * exceeds {@code lock_timeout} must surface as a {@code PessimisticLockingFailureException}.
 */
public interface SeatSaleStrategy {

    AllocationResult sell(UUID eventId, UUID orderId, Collection<UUID> seatIds);
}
