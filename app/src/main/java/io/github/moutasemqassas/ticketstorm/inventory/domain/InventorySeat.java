package io.github.moutasemqassas.ticketstorm.inventory.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "inv_seats")
public class InventorySeat {
    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "seat_id", nullable = false, updatable = false)
    private UUID seatId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status",nullable = false)
    private InventorySeatStatus status;

    @Version
    @Column(name = "version",nullable = false)
    private Long version;

    @Column(name = "created_at",nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at",nullable = false)
    private Instant updatedAt;

    protected InventorySeat() {
    }

    private InventorySeat(UUID eventId, UUID seatId) {
        this.eventId = Objects.requireNonNull(eventId, "eventId must not be null");
        this.seatId = Objects.requireNonNull(seatId, "seatId must not be null");
        this.status = InventorySeatStatus.AVAILABLE;
    }

    public static InventorySeat availableFor(UUID eventId, UUID seatId) {
        return new InventorySeat(eventId, seatId);
    }

    public InventorySeatAllocation sell(UUID orderId) {
        if (this.status != InventorySeatStatus.AVAILABLE) {
            throw new IllegalStateException("Seat is not AVAILABLE, current status: " + this.status);
        }
        InventorySeatAllocation seatAllocation = InventorySeatAllocation.create(this, orderId);
        this.status = InventorySeatStatus.SOLD;
        return seatAllocation;
    }


    @PrePersist
    void onCreate(){
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate(){
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getEventId() {
        return eventId;
    }

    public UUID getSeatId() {
        return seatId;
    }

    public InventorySeatStatus getStatus() {
        return status;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

}
