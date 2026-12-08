package io.github.moutasemqassas.ticketstorm.inventory.domain;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;


import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface InventorySeatRepository extends JpaRepository<InventorySeat, UUID> {

    boolean existsByEventId(UUID eventId);

    long countByEventId(UUID eventId);

    List<InventorySeat> findAllByEventId(UUID eventId);

    @Query("""
            SELECT s FROM InventorySeat s
            WHERE s.eventId = :eventId AND s.seatId IN :seatIds
            ORDER BY s.seatId ASC
            """)
    List<InventorySeat> findAllForOptimisticSale(@Param("eventId") UUID eventId,
                                                 @Param("seatIds") Collection<UUID> seatIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000"))
    @Query("""
            SELECT s FROM InventorySeat s
            WHERE s.eventId = :eventId AND s.seatId IN :seatIds
            ORDER BY s.seatId ASC
            """)
    List<InventorySeat> findAllForPessimisticSale(@Param("eventId") UUID eventId,
                                                  @Param("seatIds") Collection<UUID> seatIds);

}
