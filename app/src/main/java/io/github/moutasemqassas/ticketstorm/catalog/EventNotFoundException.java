package io.github.moutasemqassas.ticketstorm.catalog;

import java.util.UUID;

public class EventNotFoundException extends RuntimeException{
    public EventNotFoundException(UUID eventId) {
        super("Event " + eventId + " not found");
    }
}
