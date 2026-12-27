package io.github.moutasemqassas.ticketstorm.inventory.hold;

import java.util.UUID;

final class HoldKeys {

    private HoldKeys() {}

    static String userHolds(UUID eventId, UUID userId) {
        return "user-holds:{" + eventId + "}:" + userId;
    }

    static String holdExpiry(UUID eventId) {
        return "hold-expiry:{" + eventId + "}";
    }

    static String seatHold(UUID eventId, UUID seatId) {
        return "hold:{" + eventId + "}:" + seatId;
    }

    static String soldSeats(UUID eventId) {
        return "sold-seats:{" + eventId + "}";
    }

    static String holdExpiryProcessing(UUID eventId) {
        return "hold-expiry-processing:{" + eventId + "}";
    }
}
