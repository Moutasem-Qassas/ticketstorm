package io.github.moutasemqassas.ticketstorm.inventory;

import java.time.Instant;
import java.util.UUID;

public sealed interface ClaimResult
        permits ClaimResult.Claimed,
        ClaimResult.LimitExceeded,
        ClaimResult.SeatSold,
        ClaimResult.SeatTaken
{
    record Claimed(UUID holdId, Instant expiresAt) implements ClaimResult {
    }

    record SeatTaken(UUID seatId) implements ClaimResult {
    }

    record LimitExceeded(int remaining) implements ClaimResult {
    }

    record SeatSold(UUID seatId) implements ClaimResult{

    }

}
