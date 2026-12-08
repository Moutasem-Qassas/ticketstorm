package io.github.moutasemqassas.ticketstorm.inventory;

import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "ticketstorm.inventory.locking-mode=pessimistic")
public class PessimisticSeatAllocationIntegrationTest extends AbstractSeatAllocationIntegrationTest {
}
