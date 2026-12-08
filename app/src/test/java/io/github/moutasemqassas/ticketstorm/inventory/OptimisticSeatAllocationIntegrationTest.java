package io.github.moutasemqassas.ticketstorm.inventory;

import io.github.moutasemqassas.ticketstorm.inventory.allocation.SeatAllocationExecutor;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeat;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.*;

@TestPropertySource(properties = "ticketstorm.inventory.locking-mode=optimistic")
public class OptimisticSeatAllocationIntegrationTest extends AbstractSeatAllocationIntegrationTest {

    @MockitoSpyBean
    private SeatAllocationExecutor allocationExecutor;

    @Test
    void retryCapExhausted_shouldReturnConcurrencyConflictAndPreserveHold() {
        ClaimResult claimResult = holdService.claim(eventId, userId, seatIds);
        ClaimResult.Claimed claimed = assertInstanceOf(ClaimResult.Claimed.class, claimResult);

        doThrow(new ObjectOptimisticLockingFailureException(InventorySeat.class, seatIds.getFirst()))
                .when(allocationExecutor)
                .tryConfirmSale(eventId, userId, orderId, seatIds);

        AllocationResult result = allocationService.confirmSale(eventId, userId, orderId, seatIds, claimed.holdId());

        assertThat(result).isInstanceOf(AllocationResult.ConcurrencyConflict.class);
        verify(allocationExecutor, times(3)).tryConfirmSale(eventId, userId, orderId, seatIds);
        assertThat(holdService.verify(eventId, userId, claimed.holdId(), seatIds)).isTrue();
        assertThat(allocationRepository.findAllByEventId(eventId)).isEmpty();
    }
    }
