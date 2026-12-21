package io.github.moutasemqassas.ticketstorm.catalog.seed;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Profile;

@ConfigurationProperties(prefix = "ticketstorm.seed")
@Profile("soak")
record SoakSeedProperties(
        int soakEvents
) {
    SoakSeedProperties {
        if (soakEvents <= 0) {
            throw new IllegalArgumentException("ticketstorm.seed.soak-events must be greater than zero: " + soakEvents);
        }
    }
}
