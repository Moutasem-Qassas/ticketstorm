package io.github.moutasemqassas.ticketstorm.catalog.seed;

import io.github.moutasemqassas.ticketstorm.catalog.CatalogService;
import io.github.moutasemqassas.ticketstorm.catalog.CreateEventCommand;
import io.github.moutasemqassas.ticketstorm.catalog.domain.EventRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static io.github.moutasemqassas.ticketstorm.catalog.seed.SeatsGenerator.standardLayout;

@Component
@Profile("soak")
class SoakTestCatalogSeeder implements ApplicationRunner {

    static final String SOAK_EVENT_NAME_FORMAT = "Soak Event %04d";

    private final EventRepository eventRepository;
    private final CatalogService catalogService;
    private final Clock clock;
    private final SoakSeedProperties soakSeedProperties;

    SoakTestCatalogSeeder(EventRepository eventRepository,
                          CatalogService catalogService,
                          Clock clock,
                          SoakSeedProperties soakSeedProperties) {
        this.eventRepository = eventRepository;
        this.catalogService = catalogService;
        this.clock = clock;
        this.soakSeedProperties = soakSeedProperties;
    }

    @Override
    public void run(ApplicationArguments args) {
        Instant now = clock.instant();
        Instant saleOpensAt = now.minus(5, ChronoUnit.MINUTES);
        Instant saleClosesAt = now.plus(7, ChronoUnit.DAYS);
        Instant startsAt = now.plus(8, ChronoUnit.DAYS);

        for (int i = 1; i <= soakSeedProperties.soakEvents(); i++) {
            String name = SOAK_EVENT_NAME_FORMAT.formatted(i);
            if (eventRepository.existsByName(name)) {
                continue;
            }

            CreateEventCommand command = new CreateEventCommand(
                    name,
                    startsAt,
                    saleOpensAt,
                    saleClosesAt,
                    standardLayout()
            );

            UUID eventId = catalogService.createDraftEvent(command);
            catalogService.publishEvent(eventId);
        }
    }
}
