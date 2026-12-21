package io.github.moutasemqassas.ticketstorm.catalog.seed;

import io.github.moutasemqassas.ticketstorm.TestcontainersConfiguration;
import io.github.moutasemqassas.ticketstorm.catalog.domain.EventRepository;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

class SoakTestCatalogSeederTest {

    private static String soakEventName(int number) {
        return SoakTestCatalogSeeder.SOAK_EVENT_NAME_FORMAT.formatted(number);
    }

    @Nested
    @ApplicationModuleTest
    @ActiveProfiles("soak")
    @TestPropertySource(properties = "ticketstorm.seed.soak-events=3")
    @Import(TestcontainersConfiguration.class)
    class WhenSoakProfileActive {

        @Autowired
        private SoakTestCatalogSeeder seeder;

        @Autowired
        private EventRepository eventRepository;

        @Test
        void runTwice_seedsEachConfiguredEventExactlyOnce() throws Exception {
            // The seeder already ran once on startup; this is the second run.
            seeder.run(new DefaultApplicationArguments());

            for (int i = 1; i <= 3; i++) {
                assertThat(eventRepository.countByName(soakEventName(i))).as(soakEventName(i)).isEqualTo(1L);
            }
            assertThat(eventRepository.existsByName(soakEventName(4))).isFalse();
        }

        @Test
        void eventNamesSortInCreationOrder() {
            assertThat(soakEventName(9)).isLessThan(soakEventName(10));
            assertThat(soakEventName(99)).isLessThan(soakEventName(100));
        }
    }

    @Nested
    @ApplicationModuleTest
    @Import(TestcontainersConfiguration.class)
    class WhenSoakProfileInactive {

        @Autowired
        private ApplicationContext context;

        @Autowired
        private EventRepository eventRepository;

        @Test
        void seederAndPropertiesDoNotExist_andNoSoakEventIsSeeded() {
            assertThat(context.getBeansOfType(SoakTestCatalogSeeder.class)).isEmpty();
            assertThat(context.getBeansOfType(SoakSeedProperties.class)).isEmpty();
            assertThat(eventRepository.existsByName(soakEventName(1))).isFalse();
        }
    }
}
