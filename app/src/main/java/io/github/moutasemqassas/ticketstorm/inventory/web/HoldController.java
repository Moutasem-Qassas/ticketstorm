package io.github.moutasemqassas.ticketstorm.inventory.web;

import io.github.moutasemqassas.ticketstorm.inventory.ClaimResult;
import io.github.moutasemqassas.ticketstorm.inventory.SeatHoldService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events/{eventId}/holds")
class HoldController {

    private final SeatHoldService holdService;

    HoldController(SeatHoldService holdService) {
        this.holdService = holdService;
    }

    @PostMapping
    ResponseEntity<?> claimHold(
            @PathVariable UUID eventId,
            @RequestHeader("X-User-Id") UUID userId, // Temporarily
            @Valid @RequestBody ClaimHoldRequest request
    ) {
        ClaimResult result = holdService.claim(eventId, userId, request.seatIds());

        return switch (result) {
            case ClaimResult.Claimed claimed -> ResponseEntity
                    .status(HttpStatus.CREATED)
                    .body(new ClaimHoldResponse(claimed.holdId(), claimed.expiresAt()));

            case ClaimResult.SeatTaken held -> {
                ProblemDetail problem = ProblemTypes.problem(
                        HttpStatus.CONFLICT,
                        ProblemTypes.SEAT_HELD,
                        "Seat already held",
                        "Seat " + held.seatId() + " is already held"
                );
                problem.setProperty("seatId", held.seatId());
                yield ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
            }

            case ClaimResult.LimitExceeded limit -> {
                ProblemDetail problem = ProblemTypes.problem(
                        HttpStatus.CONFLICT,
                        ProblemTypes.HOLD_LIMIT,
                        "Hold limit exceeded",
                        "Per-user active hold limit exceeded; remaining capacity: " + limit.remaining()
                );
                problem.setProperty("remaining", limit.remaining());
                yield ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
            }

            case ClaimResult.SeatSold seatSold -> {
                ProblemDetail problem = ProblemTypes.problem(
                        HttpStatus.CONFLICT,
                        ProblemTypes.SEAT_SOLD,
                        "Seat already sold",
                        "Seat " + seatSold.seatId() + " is already sold"
                );
                problem.setProperty("seatId", seatSold.seatId());
                yield ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
            }
        };
    }

    @PostMapping("/{holdId}/release")
    ResponseEntity<Void> releaseHold(
            @PathVariable UUID eventId,
            @PathVariable UUID holdId,
            @RequestHeader("X-User-Id") UUID userId, // Temporarily
            @Valid @RequestBody ReleaseHoldRequest request
    ) {
        holdService.release(eventId, userId, request.seatIds(), holdId);
        return ResponseEntity.noContent().build();
    }
}
