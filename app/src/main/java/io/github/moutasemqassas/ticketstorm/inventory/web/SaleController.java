package io.github.moutasemqassas.ticketstorm.inventory.web;

import io.github.moutasemqassas.ticketstorm.inventory.AllocationResult;
import io.github.moutasemqassas.ticketstorm.inventory.SeatAllocationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events/{eventId}/sales")
class SaleController {

    private final SeatAllocationService allocationService;

    SaleController(SeatAllocationService allocationService) {
        this.allocationService = allocationService;
    }

    @PostMapping
    ResponseEntity<?> confirmSale(
            @PathVariable UUID eventId,
            @RequestHeader("X-User-Id") UUID userId, // Temporarily
            @Valid @RequestBody ConfirmSaleRequest request
    ) {

        UUID orderId = UUID.randomUUID(); // Temporarily

        AllocationResult allocationResult = allocationService.confirmSale(
                eventId, userId, orderId, request.seatIds(), request.holdId()
        );

        return switch (allocationResult){
            case AllocationResult.Allocated allocated -> ResponseEntity
                    .status(HttpStatus.CREATED)
                    .body(new ConfirmSaleResponse(orderId, allocated.allocationIds()));

            case AllocationResult.SeatsNotFound notFound -> {
                ProblemDetail problem = ProblemTypes.problem(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        ProblemTypes.SEATS_NOT_FOUND,
                        "Seats not found",
                        "One or more seats do not exist for event " + eventId
                );
                problem.setProperty("seatIds", notFound.seatIds());
                yield ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(problem);
            }

            case AllocationResult.SeatsUnavailable unavailable -> {
                ProblemDetail problem = ProblemTypes.problem(
                        HttpStatus.CONFLICT,
                        ProblemTypes.SEAT_UNAVAILABLE,
                        "Seats unavailable",
                        "One or more requested seats for event " + eventId + " are no longer available"
                );
                problem.setProperty("seatIds", unavailable.seatIds());
                yield ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
            }

            case AllocationResult.HoldExpiredOrInvalid expiredOrInvalid -> {
                ProblemDetail problem = ProblemTypes.problem(
                        HttpStatus.CONFLICT,
                        ProblemTypes.HOLD_EXPIRED,
                        "Hold expired or invalid",
                        "Hold " + request.holdId() + " is invalid or expired"
                );
                yield ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
            }

            case AllocationResult.ConcurrencyConflict conflict -> {
                ProblemDetail problem = ProblemTypes.problem(
                        HttpStatus.CONFLICT,
                        ProblemTypes.SEAT_UNAVAILABLE,
                        "Seats unavailable",
                        "Requested seats could not be allocated due to concurrent sales"
                );
                problem.setProperty("seatIds", request.seatIds());
                yield ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
            }

            case AllocationResult.ContentionTimeout timeout -> {
                ProblemDetail problem = ProblemTypes.problem(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        ProblemTypes.LOCK_CONTENTION,
                        "Temporary lock contention",
                        "Could not acquire seat locks in time; please retry shortly"
                );
                yield ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .header(HttpHeaders.RETRY_AFTER,"1")
                        .body(problem);
            }
        };
    }
}
