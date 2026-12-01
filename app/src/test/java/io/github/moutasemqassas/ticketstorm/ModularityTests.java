package io.github.moutasemqassas.ticketstorm;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

class ModularityTests {

    @Test
    void verifyModularStructure() {
        ApplicationModules.of(TicketstormApplication.class).verify();
    }

    @Test
    void drawModuleDiagram() {
        var modules = ApplicationModules.of(TicketstormApplication.class);
        new Documenter(modules).writeDocumentation();
    }
}