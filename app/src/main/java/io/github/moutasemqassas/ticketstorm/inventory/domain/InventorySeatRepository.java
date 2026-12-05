package io.github.moutasemqassas.ticketstorm.inventory.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface InventorySeatRepository extends JpaRepository<InventorySeat, UUID> {

    boolean existsByEventId(UUID eventId);

    long countByEventId(UUID eventId);

    List<InventorySeat> findAllByEventId(UUID eventId);

}
