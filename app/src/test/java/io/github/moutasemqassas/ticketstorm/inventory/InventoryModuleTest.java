
package io.github.moutasemqassas.ticketstorm.inventory;

import io.github.moutasemqassas.ticketstorm.TestcontainersConfiguration;
import io.github.moutasemqassas.ticketstorm.catalog.EventPublished;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeat;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatRepository;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.Scenario;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.modulith.events.core.EventPublicationRepository;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThat;


@ApplicationModuleTest
@Import(TestcontainersConfiguration.class)
class InventoryModuleTest {

    @Autowired
    private InventorySeatRepository inventorySeatRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;


    @Test
    void onEventPublished_createsAvailableSeats(Scenario scenario) {
        UUID eventId = UUID.randomUUID();
        List<UUID> seatIds = createSeatIds();

        EventPublished event = new EventPublished(eventId, seatIds);

        scenario.publish(event)
                .andWaitForStateChange(
                        () -> inventorySeatRepository.countByEventId(eventId),
                        count -> count == 3L
                )
                .andVerify(count -> assertThat(count).isEqualTo(3L));

        List<InventorySeat> seats =
                inventorySeatRepository.findAllByEventId(eventId);

        assertThat(seats)
                .hasSize(3)
                .allSatisfy(seat ->
                        assertThat(seat.getStatus())
                                .isEqualTo(InventorySeatStatus.AVAILABLE)
                );

        assertThat(seats)
                .extracting(InventorySeat::getSeatId)
                .containsExactlyInAnyOrderElementsOf(seatIds);
    }

    @Test
    void onEventPublished_isIdempotentOnRedelivery(Scenario scenario) {
        UUID eventId = UUID.randomUUID();
        List<UUID> seatIds = createSeatIds();
        EventPublished event = new EventPublished(eventId, seatIds);

        // First delivery: the real path (after commit, async, own transaction).
        scenario.publish(event)
                .andWaitForStateChange(
                        () -> inventorySeatRepository.countByEventId(eventId),
                        count -> count == 3L)
                .andVerify(count -> assertThat(count).isEqualTo(3L));

        // Second delivery: call the listener directly, on a plain instance.
        // Not the injected bean: that's a Spring proxy, and through it
        // @ApplicationModuleListener's @Async would run the call on another
        // thread, so the test couldn't see its exception.
        EventPublishedListener listener = new EventPublishedListener(inventorySeatRepository);

        assertThatCode(() -> listener.on(event)).doesNotThrowAnyException();
        assertThat(inventorySeatRepository.countByEventId(eventId)).isEqualTo(3L);
    }

    @Test
    void concurrentInventoryCreation_isProtectedByDatabaseUniqueConstraint() throws Exception {

        UUID eventId = UUID.randomUUID();
        List<UUID> seatIds = createSeatIds();

        TransactionTemplate transactionTemplate =
                new TransactionTemplate(transactionManager);

        CountDownLatch bothChecked = new CountDownLatch(2);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {

            CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(
                    () -> attemptInsert(
                            transactionTemplate,
                            eventId,
                            seatIds,
                            bothChecked
                    ),
                    executor
            );

            CompletableFuture<Boolean> second = CompletableFuture.supplyAsync(
                    () -> attemptInsert(
                            transactionTemplate,
                            eventId,
                            seatIds,
                            bothChecked
                    ),
                    executor
            );

            List<Boolean> results = List.of(
                    first.get(10, TimeUnit.SECONDS),
                    second.get(10, TimeUnit.SECONDS)
            );

            assertThat(results)
                    .containsExactlyInAnyOrder(true, false);
        }

        assertThat(inventorySeatRepository.countByEventId(eventId))
                .isEqualTo(3L);

        List<InventorySeat> seats =
                inventorySeatRepository.findAllByEventId(eventId);

        assertThat(seats)
                .extracting(InventorySeat::getSeatId)
                .containsExactlyInAnyOrderElementsOf(seatIds);
    }

    private boolean attemptInsert(
            TransactionTemplate transactionTemplate,
            UUID eventId,
            List<UUID> seatIds,
            CountDownLatch bothChecked
    ) {
        try {
            transactionTemplate.executeWithoutResult(status -> {

                assertThat(inventorySeatRepository.existsByEventId(eventId))
                        .isFalse();

                bothChecked.countDown();

                awaitBothChecks(bothChecked);

                List<InventorySeat> seats = seatIds.stream()
                        .map(seatId ->
                                InventorySeat.availableFor(eventId, seatId)
                        )
                        .toList();

                inventorySeatRepository.saveAllAndFlush(seats);
            });

            return true;

        } catch (DataIntegrityViolationException exception) {
            return false;
        }
    }

    private static void awaitBothChecks(CountDownLatch bothChecked) {
        try {
            if (!bothChecked.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException(
                        "Both transactions did not reach the synchronization barrier"
                );
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();

            throw new IllegalStateException(
                    "Interrupted while waiting for concurrent transactions",
                    exception
            );
        }
    }

    private static List<UUID> createSeatIds() {
        return List.of(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID()
        );
    }
}
