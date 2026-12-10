package io.github.moutasemqassas.ticketstorm.inventory.web;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.UniqueElements;

import java.util.List;
import java.util.UUID;

record ClaimHoldRequest(
        @NotEmpty(message = "seatIds must not be empty")
        @Size(max = 10 ,message = "cannot hold more than 10 seats at once")
        @UniqueElements(message = "seatIds must not contain duplicates")
        List< @NotNull(message = "seatId must not be null") UUID> seatIds
) {
}
