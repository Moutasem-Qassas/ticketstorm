package io.github.moutasemqassas.ticketstorm.inventory;

import io.github.moutasemqassas.ticketstorm.inventory.hold.HoldProperties;
import io.github.moutasemqassas.ticketstorm.inventory.hold.RedisHoldStore;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class SeatHoldService {

    private final HoldProperties properties;
    private final RedisHoldStore store;

    public SeatHoldService(HoldProperties properties, RedisHoldStore store) {
        this.properties = properties;
        this.store = store;
    }

    public ClaimResult claim(UUID eventId, UUID userId, List<UUID> seatIds) {
        validateInput(eventId, userId, seatIds);

        UUID holdId = UUID.randomUUID();

        return store.claim(eventId,userId,seatIds,holdId,properties.ttl(),properties.maxSeatsPerUser());
    }

    public int release(UUID eventId, UUID userId, List<UUID> seatIds, UUID holdId) {
        Objects.requireNonNull(holdId, "holdId must not be null");
        validateInput(eventId, userId, seatIds);
        return store.release(eventId, userId, seatIds, holdId);
    }

    public boolean verify(UUID eventId, UUID userId,UUID holdId, List<UUID> seatIds) {
        Objects.requireNonNull(holdId, "holdId must not be null");
        Objects.requireNonNull(seatIds, "seatIds must not be null");
        for (UUID seatId : seatIds) {
            Objects.requireNonNull(seatId, "seatId must not be null");
        }
        return store.holdsAll(eventId, userId,holdId, seatIds);
    }

    public int confirm(UUID eventId, UUID userId, List<UUID> seatIds, UUID holdId) {
        Objects.requireNonNull(holdId, "holdId must not be null");
        validateInput(eventId, userId, seatIds);

        return store.confirm(eventId, userId, seatIds, holdId, properties.soldTtl());
    }


    private static void validateInput(UUID eventId, UUID userId, List<UUID> seatIds) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        if (seatIds == null || seatIds.isEmpty()) {
            throw new IllegalArgumentException("seatIds must not be empty");
        }
        for (UUID seatId : seatIds) {
            Objects.requireNonNull(seatId, "seatId must not be null");
        }
        if (new HashSet<>(seatIds).size() != seatIds.size()) {
            throw new IllegalArgumentException("seatIds must not contain duplicates");
        }
    }



}
