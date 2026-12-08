package io.github.moutasemqassas.ticketstorm.inventory.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "inv_seat_allocations")
public class InventorySeatAllocation {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "seat_id", nullable = false, updatable = false)
    private UUID seatId;

    @Column(name = "order_id", nullable = false,  updatable = false)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private InventorySeatAllocationStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected InventorySeatAllocation(){}

    private InventorySeatAllocation(UUID eventId, UUID seatId, UUID orderId){
        this.eventId = Objects.requireNonNull(eventId, "eventId must not be null");
        this.seatId = Objects.requireNonNull(seatId, "seatId must not be null");
        this.orderId = Objects.requireNonNull(orderId, "orderId must not be null");
        this.status = InventorySeatAllocationStatus.SOLD;
    }

    static InventorySeatAllocation create(InventorySeat seat,  UUID orderId){
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(seat, "seat must not be null");
        return new InventorySeatAllocation(seat.getEventId(), seat.getSeatId() ,orderId);
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt =  now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getEventId(){
        return eventId;
    }

    public UUID getSeatId(){
        return seatId;
    }

    public UUID getOrderId(){
        return orderId;
    }

    public InventorySeatAllocationStatus getStatus(){
        return status;
    }

    public Instant getCreatedAt(){
        return createdAt;
    }

    public Instant getUpdatedAt(){
        return updatedAt;
    }



}
