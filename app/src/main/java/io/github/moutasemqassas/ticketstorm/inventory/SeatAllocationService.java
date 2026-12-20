package io.github.moutasemqassas.ticketstorm.inventory;

import io.github.moutasemqassas.ticketstorm.inventory.allocation.RetryPolicy;
import io.github.moutasemqassas.ticketstorm.inventory.allocation.SeatAllocationExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class SeatAllocationService {

    private static final Logger log = LoggerFactory.getLogger(SeatAllocationService.class);

    private final SeatAllocationExecutor executor;
    private final SeatHoldService holdService;
    private final RetryPolicy retryPolicy;

    public SeatAllocationService(SeatAllocationExecutor executor,
                                 SeatHoldService holdService,
                                 RetryPolicy retryPolicy) {
        this.executor = executor;
        this.holdService = holdService;
        this.retryPolicy = retryPolicy;
    }

    public AllocationResult confirmSale(UUID eventId,
                                        UUID userId,
                                        UUID orderId,
                                        List<UUID> seatIds,
                                        UUID holdId) {
        validateInput(eventId, userId, orderId, seatIds, holdId);

        if (!holdService.verify(eventId, userId, holdId, seatIds)) {
            return new AllocationResult.HoldExpiredOrInvalid();
        }

        AllocationResult result = runWithRetry(eventId, userId, orderId, seatIds);

        if (result instanceof AllocationResult.Allocated) {
            confirmHoldQuietly(eventId, userId, seatIds, holdId);
        }
        return result;
    }

    AllocationResult runWithRetry(UUID eventId, UUID userId, UUID orderId, List<UUID> seatIds) {
        int maxAttempts = retryPolicy.maxAttempts();
        Duration baseBackoff = retryPolicy.baseBackoff();

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return executor.tryConfirmSale(eventId, userId, orderId, seatIds);
            } catch (OptimisticLockingFailureException e) {
                if (attempt == maxAttempts) {
                    return new AllocationResult.ConcurrencyConflict();
                }
                sleepWithJitter(baseBackoff, attempt);
            } catch (PessimisticLockingFailureException e) {
                return new AllocationResult.ContentionTimeout();
            } catch (DataIntegrityViolationException e) {
                return new AllocationResult.SeatsUnavailable(List.copyOf(seatIds));
            }
        }
        return new AllocationResult.ConcurrencyConflict();
    }

    private void confirmHoldQuietly(UUID eventId, UUID userId, List<UUID> seatIds, UUID holdId) {
        try {
            holdService.confirm(eventId, userId, seatIds, holdId);
        } catch (RuntimeException e) {
            log.warn("Releasing holds for confirmed sales failed after committed sale, holdId={}", holdId, e);
        }
    }

    private static void validateInput(UUID eventId, UUID userId, UUID orderId,
                                      List<UUID> seatIds, UUID holdId) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(holdId, "holdId must not be null");
        if (seatIds == null || seatIds.isEmpty()) {
            throw new IllegalArgumentException("seatIds must not be empty");
        }
        for (UUID seatId : seatIds) {
            Objects.requireNonNull(seatId, "seatId must not be null");
        }
        if (new HashSet<>(seatIds).size() != seatIds.size()) {
            throw new IllegalArgumentException("seatIds must not contain duplicates");
        }
    }

    private static void sleepWithJitter(Duration baseBackoff, int attempt) {
        long baseMillis = baseBackoff.toMillis();
        if (baseMillis <= 0) {
            return;
        }
        long maxDelayMillis = baseMillis * (1L << (attempt - 1));
        long jitterMillis = ThreadLocalRandom.current().nextLong(maxDelayMillis + 1);
        try {
            Thread.sleep(jitterMillis);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while backing off during seat allocation", ie);
        }
    }
}
