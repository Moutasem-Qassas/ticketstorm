package io.github.moutasemqassas.ticketstorm.inventory;

import java.util.List;
import java.util.UUID;

public sealed interface AllocationResult
        permits AllocationResult.Allocated,
        AllocationResult.ConcurrencyConflict,
        AllocationResult.ContentionTimeout,
        AllocationResult.HoldExpiredOrInvalid,
        AllocationResult.SeatsUnavailable,
        AllocationResult.SeatsNotFound {

    record Allocated(List<UUID> allocationIds) implements AllocationResult {
    }

    record SeatsUnavailable(List<UUID> seatIds) implements AllocationResult {
    }

    record ConcurrencyConflict() implements AllocationResult {
    }

    record ContentionTimeout() implements AllocationResult {

    }

    record HoldExpiredOrInvalid() implements AllocationResult{

    }

    record SeatsNotFound(List<UUID> seatIds) implements AllocationResult{

    }
}
