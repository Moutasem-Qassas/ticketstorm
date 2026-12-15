package io.github.moutasemqassas.ticketstorm.inventory;

import io.github.moutasemqassas.ticketstorm.inventory.hold.HoldProperties;
import io.github.moutasemqassas.ticketstorm.inventory.hold.RedisHoldStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class SeatHoldServiceTest {

    private RedisHoldStore holdStore;
    private SeatHoldService service;

    @BeforeEach
    void setUp() {
        holdStore = mock(RedisHoldStore.class);
        HoldProperties properties = new HoldProperties(Duration.ofMinutes(5), 4, Duration.ofHours(24));
        service = new SeatHoldService(properties,holdStore);
    }

    @Test
    void claim_rejectsNullEventId() {
        assertThrows(NullPointerException.class,
                () -> service.claim(null, UUID.randomUUID(), List.of(UUID.randomUUID())));
        verifyNoInteractions(holdStore);
    }

    @Test
    void claim_rejectsNullUserId() {
        assertThrows(NullPointerException.class,
                () -> service.claim(UUID.randomUUID(), null, List.of(UUID.randomUUID())));
        verifyNoInteractions(holdStore);
    }

    @Test
    void claim_rejectsNullOrEmptySeats() {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class, () -> service.claim(eventId, userId, null));
        assertThrows(IllegalArgumentException.class, () -> service.claim(eventId, userId, List.of()));
        verifyNoInteractions(holdStore);
    }

    @Test
    void claim_rejectsNullElementInSeats() {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        List<UUID> seatsWithNull = Collections.singletonList(null);

        assertThrows(NullPointerException.class, () -> service.claim(eventId, userId, seatsWithNull));
        verifyNoInteractions(holdStore);
    }

    @Test
    void claim_rejectsDuplicateSeatIds() {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID seatId = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class,
                () -> service.claim(eventId, userId, List.of(seatId, seatId)));
        verifyNoInteractions(holdStore);
    }
}
