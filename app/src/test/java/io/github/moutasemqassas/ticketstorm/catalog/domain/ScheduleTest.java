package io.github.moutasemqassas.ticketstorm.catalog.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.*;

class ScheduleTest {

    private static final Instant T0 = Instant.parse("2026-12-05T10:00:00Z");

    @Test
    void constructor_acceptsValidOrderIncludingSaleClosingAtStart() {
        assertDoesNotThrow(() -> new Schedule(
                T0.plus(4, ChronoUnit.HOURS), // startsAt
                T0.plus(1, ChronoUnit.HOURS), // saleOpensAt
                T0.plus(4, ChronoUnit.HOURS)  // saleClosesAt == startsAt
        ));
    }

    @Test
    void constructor_throwsWhenSaleOpensAtOrAfterSaleCloses() {
        assertThrows(IllegalArgumentException.class, () -> new Schedule(
                T0.plus(5, ChronoUnit.HOURS), // startsAt
                T0.plus(3, ChronoUnit.HOURS), // saleOpensAt
                T0.plus(3, ChronoUnit.HOURS)  // saleClosesAt == saleOpensAt
        ));

        assertThrows(IllegalArgumentException.class, () -> new Schedule(
                T0.plus(5, ChronoUnit.HOURS), // startsAt
                T0.plus(4, ChronoUnit.HOURS), // saleOpensAt
                T0.plus(2, ChronoUnit.HOURS)  // saleClosesAt < saleOpensAt
        ));
    }

    @Test
    void constructor_throwsWhenSaleClosesAfterStartsAt() {
        assertThrows(IllegalArgumentException.class, () -> new Schedule(
                T0.plus(3, ChronoUnit.HOURS), // startsAt
                T0.plus(1, ChronoUnit.HOURS), // saleOpensAt
                T0.plus(4, ChronoUnit.HOURS)  // saleClosesAt > startsAt
        ));
    }
}
