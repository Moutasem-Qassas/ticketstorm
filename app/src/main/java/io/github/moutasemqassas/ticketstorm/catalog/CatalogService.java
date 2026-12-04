package io.github.moutasemqassas.ticketstorm.catalog;

import io.github.moutasemqassas.ticketstorm.catalog.domain.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

@Service
public class CatalogService {
    private final EventRepository eventRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public CatalogService(EventRepository eventRepository, ApplicationEventPublisher eventPublisher, Clock clock) {
        this.eventRepository = eventRepository;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    @Transactional
    public UUID createDraftEvent(CreateEventCommand command) {
        Schedule schedule = new Schedule(
                command.startsAt(),
                command.saleOpensAt(),
                command.saleClosesAt()
        );
        Event event = Event.createDraft(command.name(), schedule);

        for (CreateEventCommand.SeatPosition seat : command.seats()) {
            event.addSeat(new SeatLocation(seat.section(), seat.rowLabel(), seat.seatNumber()));
        }

        return eventRepository.save(event).getId();
    }


    @Transactional
    public void publishEvent(UUID eventId) {
        Event event = eventRepository.findById(eventId).orElseThrow(
                () -> new EventNotFoundException(eventId)
        );
        event.publish(clock.instant());
        List<UUID> seatIds = event.getSeats().stream().map(Seat::getId).toList();

        eventPublisher.publishEvent(new EventPublished(eventId, seatIds));
    }


}
