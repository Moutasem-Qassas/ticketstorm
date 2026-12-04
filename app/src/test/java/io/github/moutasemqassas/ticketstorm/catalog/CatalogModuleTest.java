package io.github.moutasemqassas.ticketstorm.catalog;

import io.github.moutasemqassas.ticketstorm.TestcontainersConfiguration;
import io.github.moutasemqassas.ticketstorm.catalog.domain.Event;
import io.github.moutasemqassas.ticketstorm.catalog.domain.EventRepository;
import io.github.moutasemqassas.ticketstorm.catalog.domain.Seat;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.AssertablePublishedEvents;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@ApplicationModuleTest
@Import({TestcontainersConfiguration.class, CatalogModuleTest.FixedClockConfig.class})
class CatalogModuleTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-05T10:00:00Z");

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    private CatalogService catalogService;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private TransactionTemplate txTemplate;

    @Test
    void publish_emitsEventPublishedWithAllSeatIds(AssertablePublishedEvents events) {
        List<CreateEventCommand.SeatPosition> seatPositions = List.of(
                new CreateEventCommand.SeatPosition("VIP", "A", "1"),
                new CreateEventCommand.SeatPosition("VIP", "A", "2")
        );

        CreateEventCommand command = new CreateEventCommand(
                "Flash Concert",
                FIXED_NOW.plus(5, ChronoUnit.HOURS),
                FIXED_NOW.plus(1, ChronoUnit.HOURS),
                FIXED_NOW.plus(4, ChronoUnit.HOURS),
                seatPositions
        );

        UUID eventId = catalogService.createDraftEvent(command);
        catalogService.publishEvent(eventId);

        List<UUID> actualSeatIds = txTemplate.execute(status -> {
            Event saved = eventRepository.findById(eventId).orElseThrow();
            return saved.getSeats().stream().map(Seat::getId).toList();
        });

        assertThat(events.ofType(EventPublished.class))
                .singleElement()
                .satisfies(published -> {
                    assertThat(published.eventId()).isEqualTo(eventId);
                    assertThat(published.seatIds()).containsExactlyInAnyOrderElementsOf(actualSeatIds);
                });


    }
}
