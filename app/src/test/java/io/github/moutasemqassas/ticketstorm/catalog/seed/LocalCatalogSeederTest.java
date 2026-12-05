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

import static org.assertj.core.api.Assertions.assertThat;

class LocalCatalogSeederTest {

    @Nested
    @ApplicationModuleTest
    @ActiveProfiles("local")
    @Import(TestcontainersConfiguration.class)
    class WhenLocalProfileActive {

        @Autowired
        private LocalCatalogSeeder seeder;

        @Autowired
        private EventRepository eventRepository;

        @Test
        void runTwice_seedsExactlyOneDemoEvent() throws Exception {
            seeder.run(new DefaultApplicationArguments());

            assertThat(eventRepository.countByName(LocalCatalogSeeder.DEMO_EVENT_NAME)).isEqualTo(1L);
        }
    }

    @Nested
    @ApplicationModuleTest
    @Import(TestcontainersConfiguration.class)
    class WhenLocalProfileInactive {

        @Autowired
        private ApplicationContext context;

        @Autowired
        private EventRepository eventRepository;

        @Test
        void seederBeanDoesNotExist_andDemoEventIsNotSeeded() {
            assertThat(context.getBeansOfType(LocalCatalogSeeder.class)).isEmpty();
            assertThat(eventRepository.existsByName(LocalCatalogSeeder.DEMO_EVENT_NAME)).isFalse();
        }
    }
}
