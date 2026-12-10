package io.github.moutasemqassas.ticketstorm.inventory;

import io.github.moutasemqassas.ticketstorm.TestcontainersConfiguration;
import io.github.moutasemqassas.ticketstorm.inventory.domain.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.AssertablePublishedEvents;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@ApplicationModuleTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class InventoryHttpEndToEndTest {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private InventorySeatRepository seatRepository;

    @Autowired
    private InventorySeatAllocationRepository allocationRepository;

    @Autowired
    private SeatHoldService holdService;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void claimThenConfirmSale_endToEndOverHttp_sellsSeatsReleasesHoldAndPublishesEvent(
            AssertablePublishedEvents events) throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID seat1 = UUID.randomUUID();
        UUID seat2 = UUID.randomUUID();
        List<UUID> seatIds = List.of(seat1, seat2);

        seatRepository.save(InventorySeat.availableFor(eventId, seat1));
        seatRepository.save(InventorySeat.availableFor(eventId, seat2));

        // 1. Claim hold over HTTP
        var claimResult = mvc.post().uri("/api/v1/events/{eventId}/holds", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"seatIds": ["%s", "%s"]}
                        """.formatted(seat1, seat2))
                .exchange();

        assertThat(claimResult).hasStatus(HttpStatus.CREATED);
        JsonNode claimJson = objectMapper.readTree(claimResult.getResponse().getContentAsString());
        UUID holdId = UUID.fromString(claimJson.get("holdId").asText());
        assertThat(claimJson.get("expiresAt").asText()).isNotBlank();

        // 2. Confirm sale over HTTP using the returned holdId
        var saleResult = mvc.post().uri("/api/v1/events/{eventId}/sales", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"holdId": "%s", "seatIds": ["%s", "%s"]}
                        """.formatted(holdId, seat1, seat2))
                .exchange();

        assertThat(saleResult).hasStatus(HttpStatus.CREATED);
        JsonNode saleJson = objectMapper.readTree(saleResult.getResponse().getContentAsString());
        UUID orderId = UUID.fromString(saleJson.get("orderId").asText());
        assertThat(saleJson.get("allocationIds")).hasSize(2);

        // 3. Verify PostgreSQL state, Redis release, and Modulith domain event
        assertThat(seatRepository.findAllByEventId(eventId))
                .hasSize(2)
                .allMatch(seat -> seat.getStatus() == InventorySeatStatus.SOLD);

        assertThat(allocationRepository.findAllByEventId(eventId))
                .hasSize(2)
                .allMatch(allocation -> allocation.getStatus() == InventorySeatAllocationStatus.SOLD);

        assertThat(holdService.verify(eventId, userId, holdId, seatIds)).isFalse();

        assertThat(events.ofType(SaleConfirmed.class))
                .containsExactly(new SaleConfirmed(eventId, orderId, userId, seatIds));
    }
}
