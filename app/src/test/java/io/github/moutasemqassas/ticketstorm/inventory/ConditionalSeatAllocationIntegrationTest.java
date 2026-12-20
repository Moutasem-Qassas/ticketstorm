package io.github.moutasemqassas.ticketstorm.inventory;

import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "ticketstorm.inventory.locking-mode=conditional")
public class ConditionalSeatAllocationIntegrationTest extends AbstractSeatAllocationIntegrationTest{

}
