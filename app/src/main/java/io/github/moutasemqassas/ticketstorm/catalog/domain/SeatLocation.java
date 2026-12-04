package io.github.moutasemqassas.ticketstorm.catalog.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.util.Locale;


@Embeddable
public record SeatLocation(
        @Column(name = "section",nullable = false) String section,
        @Column(name = "row_label", nullable = false) String rowLabel,
        @Column(name = "seat_number", nullable = false) String seatNumber
) {
    public SeatLocation {
        section = normalize(section,"section");
        rowLabel = normalize(rowLabel,"rowLabel");
        seatNumber = normalize(seatNumber,"seatNumber");
    }

    private static String normalize(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Seat " + fieldName + " must not be blank");
        }
        return value.trim().toUpperCase(Locale.ROOT);
    }
}
