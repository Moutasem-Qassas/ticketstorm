package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class InventoryAllocationConfiguration {
    @Bean
    SeatLockingStrategy seatLockingStrategy(InventoryProperties properties,
                                            InventorySeatRepository seatRepository) {
        return switch (properties.lockingMode()) {
            case PESSIMISTIC -> new PessimisticSeatLockingStrategy(seatRepository);
            case OPTIMISTIC -> new OptimisticSeatLockingStrategy(seatRepository,
                    properties.maxAttempts(),
                    properties.baseBackoff()
            );
        };
    }
}
