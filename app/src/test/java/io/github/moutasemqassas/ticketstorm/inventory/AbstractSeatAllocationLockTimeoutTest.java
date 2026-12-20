package io.github.moutasemqassas.ticketstorm.inventory;

import io.github.moutasemqassas.ticketstorm.TestcontainersConfiguration;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeat;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@ApplicationModuleTest
@Import(TestcontainersConfiguration.class)
abstract class AbstractSeatAllocationLockTimeoutTest {

    @Autowired
    private SeatAllocationService allocationService;

    @Autowired
    private SeatHoldService holdService;

    @Autowired
    private InventorySeatRepository seatRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private UUID eventId;
    private UUID seatId;

    @BeforeEach
    void setUp() {
        eventId = UUID.randomUUID();
        seatId = UUID.randomUUID();
        seatRepository.save(InventorySeat.availableFor(eventId, seatId));
    }

    @Test
    void confirmSale_whenRowIsLocked_returnsContentionTimeoutWithinLimit() throws Exception {
        UUID userId = UUID.randomUUID();
        ClaimResult claimResult = holdService.claim(eventId, userId, List.of(seatId));
        assertThat(claimResult).isInstanceOf(ClaimResult.Claimed.class);
        UUID holdId = ((ClaimResult.Claimed) claimResult).holdId();

        CountDownLatch lockAcquired = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> holderTask = executor.submit(() -> {
                transactionTemplate.executeWithoutResult(status -> {
                    holdRowLockOn(seatId);
                    lockAcquired.countDown();

                    try {
                        Thread.sleep(4500);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Interrupted while holding lock", e);
                    }
                });
            });

            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();

            Instant start = Instant.now();
            AllocationResult result = allocationService.confirmSale(
                    eventId, userId, UUID.randomUUID(), List.of(seatId), holdId
            );
            Duration elapsed = Duration.between(start, Instant.now());

            assertThat(result).isInstanceOf(AllocationResult.ContentionTimeout.class);
            assertThat(elapsed).isLessThan(Duration.ofSeconds(4));

            holderTask.get(10, TimeUnit.SECONDS);
        }
    }

    /**
     * Takes a row lock on the seat, inside the caller's transaction, whatever locking mode
     * the test runs in. The lock is held until that transaction ends.
     */
    private void holdRowLockOn(UUID seatId) {
        seatRepository.findAllForPessimisticSale(eventId, List.of(seatId));
    }
}
