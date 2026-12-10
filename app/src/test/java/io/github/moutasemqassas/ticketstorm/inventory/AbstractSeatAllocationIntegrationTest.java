package io.github.moutasemqassas.ticketstorm.inventory;

import io.github.moutasemqassas.ticketstorm.TestcontainersConfiguration;
import io.github.moutasemqassas.ticketstorm.inventory.domain.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.AssertablePublishedEvents;
import org.springframework.test.context.event.ApplicationEvents;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.*;

@ApplicationModuleTest
@Import(TestcontainersConfiguration.class)
public abstract class AbstractSeatAllocationIntegrationTest {

    @Autowired
    protected SeatHoldService holdService;
    @Autowired
    protected SeatAllocationService allocationService;
    @Autowired
    protected InventorySeatRepository seatRepository;
    @Autowired
    protected InventorySeatAllocationRepository allocationRepository;
    @Autowired
    protected StringRedisTemplate redisTemplate;

    protected UUID eventId;
    protected UUID userId;
    protected UUID orderId;
    protected List<UUID> seatIds;

    @BeforeEach
    void setup() {

        eventId = UUID.randomUUID();
        userId = UUID.randomUUID();
        orderId = UUID.randomUUID();
        seatIds = List.of(UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID());

        for (UUID seatId : seatIds) {
            seatRepository.save(InventorySeat.availableFor(eventId,
                    seatId));
        }
    }

    @Test
    void happyPath_seatsSoldAndOneAllocationAndEventPublishedAndHoldsReleased(AssertablePublishedEvents events) {

        ClaimResult claimResult = holdService.claim(eventId,
                userId,
                seatIds);

        ClaimResult.Claimed claimed = assertInstanceOf(ClaimResult.Claimed.class,
                claimResult);
        UUID holdId = claimed.holdId();

        AllocationResult allocationResult = allocationService.confirmSale(eventId,
                userId,
                orderId,
                seatIds,
                holdId);
        AllocationResult.Allocated allocated = assertInstanceOf(AllocationResult.Allocated.class,
                allocationResult);

        assertThat(allocated.allocationIds()).hasSize(3);

        assertThat(seatRepository.findAllByEventId(eventId)).hasSize(3)
                .allMatch(seat -> seat.getStatus() == InventorySeatStatus.SOLD);

        assertThat(allocationRepository.findAllByEventId(eventId)).hasSize(3)
                .allMatch(allocation -> allocation.getStatus() == InventorySeatAllocationStatus.SOLD);

        assertThat(events.ofType(SaleConfirmed.class))
                .containsExactly(new SaleConfirmed(eventId,
                        orderId,
                        userId,
                        seatIds));

        assertThat(holdService.verify(eventId,
                userId,
                holdId,
                seatIds)).isFalse();

    }

    @Test
    void invalidOrExpiredHold_shouldNotAllocateAnySeatAndNoSaleConfirmedEventPublished(AssertablePublishedEvents events) {
        ClaimResult claimResult = holdService.claim(eventId,
                userId,
                seatIds);

        ClaimResult.Claimed claimed = assertInstanceOf(ClaimResult.Claimed.class,
                claimResult);

        redisTemplate.delete("hold:{" + eventId + "}:" + seatIds.getFirst());

        AllocationResult expiredResult = allocationService.confirmSale(eventId,
                userId,
                orderId,
                seatIds,
                claimed.holdId());
        assertThat(expiredResult).isInstanceOf(AllocationResult.HoldExpiredOrInvalid.class);

        AllocationResult invalidResult = allocationService.confirmSale(eventId,
                userId,
                orderId,
                seatIds,
                UUID.randomUUID());
        assertThat(invalidResult).isInstanceOf(AllocationResult.HoldExpiredOrInvalid.class);

        assertThat(events.ofType(SaleConfirmed.class)).isNullOrEmpty();

        assertThat(allocationRepository.findAllByEventId(eventId)).isEmpty();

        assertThat(seatRepository.findAllByEventId(eventId)).hasSize(3)
                .allMatch(seat -> seat.getStatus() == InventorySeatStatus.AVAILABLE);

    }

    @Test
    void foreignHold_shouldNotAllocateAndNoSaleConfirmedEventPublished(AssertablePublishedEvents events) {
        ClaimResult claimResult = holdService.claim(eventId,
                userId,
                seatIds);
        ClaimResult.Claimed claimed = assertInstanceOf(ClaimResult.Claimed.class,
                claimResult);

        UUID foreignUserId = UUID.randomUUID();

        AllocationResult result = allocationService.confirmSale(eventId,
                foreignUserId,
                orderId,
                seatIds,
                claimed.holdId());

        assertThat(result).isInstanceOf(AllocationResult.HoldExpiredOrInvalid.class);

        assertThat(allocationRepository.findAllByEventId(eventId)).isEmpty();

        assertThat(seatRepository.findAllByEventId(eventId)).hasSize(3)
                .allMatch(seat -> seat.getStatus() == InventorySeatStatus.AVAILABLE);

        assertThat(holdService.verify(eventId,
                foreignUserId,
                claimed.holdId(),
                seatIds)).isFalse();

        assertThat(holdService.verify(eventId,
                userId,
                claimed.holdId(),
                seatIds)).isTrue();

        assertThat(events.ofType(SaleConfirmed.class)).isNullOrEmpty();
    }

    @Test
    void soldSeat_shouldRejectTheAllocationAndNoSaleConfirmedEventPublished(AssertablePublishedEvents events) {
        UUID secondUserId = UUID.randomUUID();
        UUID secondOrderId = UUID.randomUUID();
        UUID firstSeatId = seatIds.getFirst();

        ClaimResult firstClaim = holdService.claim(eventId,
                userId,
                List.of(firstSeatId));
        ClaimResult.Claimed firstClaimed = assertInstanceOf(ClaimResult.Claimed.class,
                firstClaim);
        AllocationResult firstAllocation = allocationService.confirmSale(eventId,
                userId,
                orderId,
                List.of(firstSeatId),
                firstClaimed.holdId());

        AllocationResult.Allocated firstAllocated = assertInstanceOf(AllocationResult.Allocated.class,
                firstAllocation);

        ClaimResult secondClaim = holdService.claim(eventId,
                secondUserId,
                seatIds);
        ClaimResult.Claimed secondClaimed = assertInstanceOf(ClaimResult.Claimed.class,
                secondClaim);

        AllocationResult secondAllocation = allocationService.confirmSale(eventId,
                secondUserId,
                secondOrderId,
                seatIds,
                secondClaimed.holdId());
        AllocationResult.SeatsUnavailable result = assertInstanceOf(AllocationResult.SeatsUnavailable.class,
                secondAllocation);

        assertThat(allocationRepository.findAllByEventId(eventId)).hasSize(1)
                .allMatch(allocation -> allocation.getStatus() == InventorySeatAllocationStatus.SOLD);


        assertThat(result.seatIds()).containsExactly(firstSeatId);

        List<InventorySeat> allSeats = seatRepository.findAllByEventId(eventId);

        assertThat(allSeats).filteredOn(seat -> seat.getStatus() == InventorySeatStatus.SOLD)
                .extracting(InventorySeat::getSeatId)
                .containsExactly(firstSeatId);

        assertThat(allSeats).filteredOn(seat -> seat.getStatus() == InventorySeatStatus.AVAILABLE)
                .extracting(InventorySeat::getSeatId)
                .containsExactlyInAnyOrder(seatIds.get(1),
                        seatIds.get(2));

        assertThat(events.ofType(SaleConfirmed.class)).containsExactly(new SaleConfirmed(eventId,
                orderId,
                userId,
                List.of(firstSeatId)));
    }

    @Test
    void concurrentRaceOnTheSameSeat_OnlyOneAllocation()
            throws Exception {
        UUID targetSeatId = seatIds.getFirst();
        int threadsCount = 10;

        CountDownLatch ready = new CountDownLatch(threadsCount);
        CountDownLatch startGate = new CountDownLatch(1);

        List<AllocationResult> results = new ArrayList<>(threadsCount);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<AllocationResult>> futures = new ArrayList<>(threadsCount);

            for (int i = 0; i < threadsCount; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    startGate.await(5,
                            TimeUnit.SECONDS);
                    return allocationService.runWithRetry(
                            eventId,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            List.of(targetSeatId)
                    );
                }));
            }

            assertThat(ready.await(5,
                    TimeUnit.SECONDS)).isTrue();
            startGate.countDown();

            for (Future<AllocationResult> future : futures) {
                results.add(future.get(10,
                        TimeUnit.SECONDS));
            }
        }

        long allocatedCount = results.stream()
                .filter(r -> r instanceof AllocationResult.Allocated)
                .count();
        assertThat(allocatedCount).isEqualTo(1);

        assertThat(results)
                .filteredOn(r -> !(r instanceof AllocationResult.Allocated))
                .allMatch(r -> r instanceof AllocationResult.SeatsUnavailable
                        || r instanceof AllocationResult.ConcurrencyConflict);

        assertThat(allocationRepository.findAllByEventId(eventId)).hasSize(1)
                .allMatch(allocation ->
                        allocation.getStatus() == InventorySeatAllocationStatus.SOLD);

        assertThat(seatRepository.findAllByEventId(eventId))
                .filteredOn(seat -> seat.getStatus() == InventorySeatStatus.SOLD)
                .extracting(InventorySeat::getSeatId)
                .containsExactly(targetSeatId);


    }

    @Test
    void missingSeats_shouldReturnsSeatsNotFoundResult(AssertablePublishedEvents events){
        List<UUID> requestedSeats = new ArrayList<>(seatIds);
        UUID missingSeat = UUID.randomUUID();
        requestedSeats.add(missingSeat);

        ClaimResult claimResult = holdService.claim(eventId,userId,requestedSeats);
        ClaimResult.Claimed claimed = assertInstanceOf(ClaimResult.Claimed.class, claimResult);

        AllocationResult allocationResult = allocationService.confirmSale(eventId,userId,orderId,requestedSeats,claimed.holdId());
        AllocationResult.SeatsNotFound result = assertInstanceOf(AllocationResult.SeatsNotFound.class,allocationResult);

        assertThat(allocationRepository.findAllByEventId(eventId)).isEmpty();

        assertThat(result.seatIds()).containsExactly(missingSeat);

        assertThat(seatRepository.findAllByEventId(eventId))
                .allMatch(seat -> seat.getStatus() == InventorySeatStatus.AVAILABLE);

        assertThat(events.ofType(SaleConfirmed.class)).isNullOrEmpty();
    }

}
