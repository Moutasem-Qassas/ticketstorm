package io.github.moutasemqassas.ticketstorm.inventory.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;
import java.util.List;

public interface InventorySeatAllocationRepository extends JpaRepository<InventorySeatAllocation, UUID> {


    List<InventorySeatAllocation> findAllByEventId(UUID eventId);
}
