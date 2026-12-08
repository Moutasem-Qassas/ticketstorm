package io.github.moutasemqassas.ticketstorm.catalog.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.UuidGenerator;

import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "cat_seats")
public class Seat {
    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false, updatable = false)
    private Event event;

    @Embedded
    private SeatLocation location;

    protected Seat() {}

    Seat(Event event, SeatLocation location) {
        this.event = Objects.requireNonNull(event, "event must not be null");
        this.location = Objects.requireNonNull(location, "location must not be null");
    }

    public UUID getId() {
        return id;
    }

    public Event getEvent() {
        return event;
    }

    public SeatLocation getLocation() {
        return location;
    }

    // Location uniquely identifies a seat within its owning Event aggregate; excluding event avoids lazy proxy inequality.
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Seat other)) return false;
        return Objects.equals(location, other.location);
    }

    @Override
    public int hashCode() {
        return Objects.hash(location);
    }

}
