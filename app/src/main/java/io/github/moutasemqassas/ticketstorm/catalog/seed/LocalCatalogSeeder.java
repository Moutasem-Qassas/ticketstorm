package io.github.moutasemqassas.ticketstorm.catalog.seed;

import io.github.moutasemqassas.ticketstorm.catalog.CatalogService;
import io.github.moutasemqassas.ticketstorm.catalog.CreateEventCommand;
import io.github.moutasemqassas.ticketstorm.catalog.CreateEventCommand.SeatPosition;
import io.github.moutasemqassas.ticketstorm.catalog.domain.EventRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Component
@Profile("local")
class LocalCatalogSeeder implements ApplicationRunner {

    static final String DEMO_EVENT_NAME = "TicketStorm Flash Sale Demo";
    private static final List<String> SECTIONS = List.of("VIP", "NORTH", "SOUTH", "EAST", "WEST");
    private static final int ROWS_PER_SECTION = 10;
    private static final int SEATS_PER_ROW = 10;

    private final EventRepository eventRepository;
    private final CatalogService catalogService;
    private final Clock clock;

    LocalCatalogSeeder(EventRepository eventRepository,
                       CatalogService catalogService,
                       Clock clock) {
        this.eventRepository = eventRepository;
        this.catalogService = catalogService;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (eventRepository.existsByName(DEMO_EVENT_NAME)) {
            return;
        }

        Instant now = clock.instant();
        Instant saleOpensAt = now.minus(5, ChronoUnit.MINUTES);
        Instant saleClosesAt = now.plus(7, ChronoUnit.DAYS);
        Instant startsAt = now.plus(8, ChronoUnit.DAYS);

        CreateEventCommand command = new CreateEventCommand(
                DEMO_EVENT_NAME,
                startsAt,
                saleOpensAt,
                saleClosesAt,
                generate500Seats()
        );

        UUID eventId = catalogService.createDraftEvent(command);
        catalogService.publishEvent(eventId);
    }

    private static List<SeatPosition> generate500Seats() {
        List<SeatPosition> seats = new ArrayList<>(SECTIONS.size() * ROWS_PER_SECTION * SEATS_PER_ROW);
        for (String section : SECTIONS) {
            for (int r = 0; r < ROWS_PER_SECTION; r++) {
                String row = String.valueOf((char) ('A' + r));
                for (int num = 1; num <= SEATS_PER_ROW; num++) {
                    seats.add(new SeatPosition(section, row, String.valueOf(num)));
                }
            }
        }
        return seats;
    }
}
