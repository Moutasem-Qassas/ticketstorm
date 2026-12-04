package io.github.moutasemqassas.ticketstorm.catalog.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.*;

class EventTest {
    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");

    private Schedule validSchedule(){
        return new Schedule(
                NOW.plus(5, ChronoUnit.HOURS), // startsAt
                NOW.plus(1, ChronoUnit.HOURS), // saleOpensAt
                NOW.plus(4, ChronoUnit.HOURS));  // saleClosesAt
    }

    @Test
    void addSeat_addsSeatsToDraft() {
        Event event = Event.createDraft("Concert", validSchedule());

        Seat seat1 = event.addSeat(new SeatLocation("VIP", "A", "1"));
        Seat seat2 = event.addSeat(new SeatLocation("VIP", "A", "2"));

        assertEquals(2, event.getSeats().size());
        assertTrue(event.getSeats().contains(seat1));
        assertTrue(event.getSeats().contains(seat2));
    }

    @Test
    void addSeat_throwsAfterPublish() {
        Event event = Event.createDraft("Concert", validSchedule());
        event.publish(NOW);

        assertThrows(IllegalStateException.class,
                () -> event.addSeat(new SeatLocation("VIP", "A", "1")));
    }

    @Test
    void addSeat_throwsOnDuplicateLocation() {
        Event event = Event.createDraft("Concert", validSchedule());
        event.addSeat(new SeatLocation("VIP", "A", "1"));

        assertThrows(IllegalArgumentException.class,
                () -> event.addSeat(new SeatLocation("VIP", "A", "1")));
    }

    @Test
    void publish_throwsWhenPublishedTwice() {
        Event event = Event.createDraft("Concert", validSchedule());
        event.publish(NOW);

        assertThrows(IllegalStateException.class, () -> event.publish(NOW));
    }

    @Test
    void publish_throwsAfterSaleClosed() {
        Schedule schedule = validSchedule();
        Event event = Event.createDraft("Concert", schedule);

        assertThrows(IllegalStateException.class,
                () -> event.publish(schedule.saleClosesAt()));
    }

    @Test
    void addSeat_throwsOnDuplicateAfterNormalization() {
        Event draft =Event.createDraft("movie", validSchedule());
        draft.addSeat(new SeatLocation("vip", "A", "1"));

        assertThrows(IllegalArgumentException.class, () -> {
            draft.addSeat(new SeatLocation("vip", "a", "1"));
        });
    }

}
