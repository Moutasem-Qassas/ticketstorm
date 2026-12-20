package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatAllocationRepository;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

@Configuration
public class InventoryAllocationConfiguration {
    @Bean
    SeatSaleStrategy seatSaleStrategy(
            InventoryProperties properties,
            InventorySeatRepository seatRepository,
            InventorySeatAllocationRepository allocationRepository,
            NamedParameterJdbcTemplate jdbcTemplate
    ) {
        return switch (properties.lockingMode()) {
            case PESSIMISTIC ->
                    new PessimisticSeatSaleStrategy(seatRepository, allocationRepository);

            case OPTIMISTIC ->
                    new OptimisticSeatSaleStrategy(seatRepository, allocationRepository);

            case CONDITIONAL ->
                new ConditionalJdbcSeatSaleStrategy(jdbcTemplate);
        };
    }
    @Bean
    RetryPolicy retryPolicy(InventoryProperties properties) {
        return switch (properties.lockingMode()) {
            case PESSIMISTIC, CONDITIONAL -> RetryPolicy.none();
            case OPTIMISTIC -> new RetryPolicy(
                    properties.maxAttempts(),
                    properties.baseBackoff()
            );
        };
    }
}
