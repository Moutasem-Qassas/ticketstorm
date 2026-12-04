package io.github.moutasemqassas.ticketstorm.catalog.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.*;

@Entity
@Table(name = "cat_events")
public class Event {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "name", nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private EventStatus status;

    @OneToMany(
            mappedBy = "event",
            fetch = FetchType.LAZY,
            cascade = CascadeType.ALL,
            orphanRemoval = true
    )
    private Set<Seat> seats = new HashSet<>();

    @Embedded
    private Schedule schedule;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Event() {
    }

    private Event(String name, Schedule schedule) {
        validateName(name);
        this.schedule = Objects.requireNonNull(schedule, "schedule must not be null");
        this.name = name.trim();
        this.status = EventStatus.DRAFT;
    }

    public static Event createDraft(String name, Schedule schedule) {
        return new Event(name, schedule);
    }

    public void publish(Instant now) {
        if (this.status == EventStatus.PUBLISHED) {
            throw new IllegalStateException("Event already published");
        }
        if (this.schedule.hasSaleClosedBy(now)) {
            throw new IllegalStateException("Sale has already closed");
        }
        this.status = EventStatus.PUBLISHED;
    }

    public boolean isSaleOpenAt(Instant at) {
        return this.status == EventStatus.PUBLISHED && this.schedule.isSaleOpenAt(at);
    }

    public Seat addSeat(SeatLocation location) {
        if(this.status != EventStatus.DRAFT) {
            throw new IllegalStateException("Seats can only be added while the event is in DRAFT status");
        }
        Seat seat = new Seat(this, location);
        if (!this.seats.add(seat)) {
            throw new IllegalArgumentException("Duplicate seat location for this event: " + location);
        }
        return seat;
    }

    private static void validateName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Event name must not be blank");
        }
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public EventStatus getStatus() {
        return status;
    }

    public Schedule getSchedule() {
        return schedule;
    }

    public Set<Seat> getSeats() {
        return Collections.unmodifiableSet(seats);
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
