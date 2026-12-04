package io.github.moutasemqassas.ticketstorm.catalog;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;

public record CreateEventCommand(
        @NotBlank String name,
        @NotNull Instant startsAt,
        @NotNull Instant saleOpensAt,
        @NotNull Instant saleClosesAt,
        @NotEmpty List<@Valid SeatPosition> seats
) {
    public CreateEventCommand {
        seats = List.copyOf(seats);
    }

    public record SeatPosition(
            @NotBlank String section,
            @NotBlank String rowLabel,
            @NotBlank String seatNumber
    ) {}
}
