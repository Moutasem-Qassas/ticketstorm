package io.github.moutasemqassas.ticketstorm.catalog.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.time.Instant;
import java.util.Objects;

@Embeddable
public record Schedule(
        @Column(name = "starts_at", nullable = false) Instant startsAt,
        @Column(name = "sale_opens_at", nullable = false) Instant saleOpensAt,
        @Column(name = "sale_closes_at", nullable = false) Instant saleClosesAt
) {
    public Schedule {
        Objects.requireNonNull(startsAt, "startsAt must not be null");
        Objects.requireNonNull(saleOpensAt, "saleOpensAt must not be null");
        Objects.requireNonNull(saleClosesAt, "saleClosesAt must not be null");

        if (!saleOpensAt.isBefore(saleClosesAt) || saleClosesAt.isAfter(startsAt)) {
            throw new IllegalArgumentException(
                    "Invalid schedule: saleOpensAt must be before saleClosesAt, and saleClosesAt must not be after startsAt"
            );
        }
    }

    public boolean isSaleOpenAt(Instant at) {
        return !at.isBefore(saleOpensAt) && at.isBefore(saleClosesAt);
    }

    public boolean hasSaleClosedBy(Instant at) {
        return !at.isBefore(saleClosesAt);
    }
}
