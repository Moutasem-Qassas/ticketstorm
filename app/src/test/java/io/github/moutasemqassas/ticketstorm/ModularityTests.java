package io.github.moutasemqassas.ticketstorm;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;


class ModularityTests {

    @Test
    void verifyModularStructure() {
        ApplicationModules.of(TicketstormApplication.class).verify();
    }
}