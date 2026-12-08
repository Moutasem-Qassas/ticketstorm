package io.github.moutasemqassas.ticketstorm.inventory.domain;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

public class InventorySeatTest {

    @Test
    void sell_onAvailableSeat_marksSeatSoldAndReturnsSeatAllocation(){
        UUID eventId = UUID.randomUUID();
        UUID seatId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        InventorySeat seat = InventorySeat.availableFor(eventId, seatId);

        InventorySeatAllocation allocation = seat.sell(orderId);

        assertThat(seat.getStatus()).isEqualTo(InventorySeatStatus.SOLD);
        assertThat(allocation.getSeatId()).isEqualTo(seatId);
        assertThat(allocation.getOrderId()).isEqualTo(orderId);
        assertThat(allocation.getEventId()).isEqualTo(eventId);
        assertThat(allocation.getStatus()).isEqualTo(InventorySeatAllocationStatus.SOLD);
    }

    @Test
    void sell_onAlreadySoldSeat_throwsAndLeavesSeatUnchanged(){
        UUID eventId = UUID.randomUUID();
        UUID seatId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        InventorySeat seat = InventorySeat.availableFor(eventId, seatId);
        seat.sell(orderId);

        assertThatThrownBy(() -> seat.sell(UUID.randomUUID())).isInstanceOf(IllegalStateException.class);

        assertThat(seat.getStatus()).isEqualTo(InventorySeatStatus.SOLD);
    }

    @Test
    void sell_onNullOrderId_throwsAndLeavesSeatUnchanged(){
        UUID eventId = UUID.randomUUID();
        UUID seatId = UUID.randomUUID();
        InventorySeat seat = InventorySeat.availableFor(eventId, seatId);

        assertThatThrownBy(() -> seat.sell(null)).isInstanceOf(NullPointerException.class);

        assertThat(seat.getStatus()).isEqualTo(InventorySeatStatus.AVAILABLE);


    }
}
