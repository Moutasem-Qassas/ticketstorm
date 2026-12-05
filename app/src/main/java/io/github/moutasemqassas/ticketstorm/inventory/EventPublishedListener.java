package io.github.moutasemqassas.ticketstorm.inventory;

import io.github.moutasemqassas.ticketstorm.catalog.EventPublished;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeat;
import io.github.moutasemqassas.ticketstorm.inventory.domain.InventorySeatRepository;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
class EventPublishedListener {
    private final InventorySeatRepository inventorySeatRepository;

    EventPublishedListener(InventorySeatRepository inventorySeatRepository) {
        this.inventorySeatRepository = inventorySeatRepository;
    }

    @ApplicationModuleListener
    void on(EventPublished eventPublished) {
        if (inventorySeatRepository.existsByEventId(eventPublished.eventId())){
            return;
        }

        List<InventorySeat> seats = eventPublished.seatIds().stream()
                .map(seatId -> InventorySeat.availableFor(eventPublished.eventId(),seatId)).toList();

        inventorySeatRepository.saveAll(seats);
    }
}
