package io.github.moutasemqassas.ticketstorm.catalog.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface EventRepository extends JpaRepository<Event, UUID> {

    boolean existsByName(String name);

    long countByName(String name);
}
