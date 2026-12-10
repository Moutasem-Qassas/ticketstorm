package io.github.moutasemqassas.ticketstorm.inventory.web;

import io.github.moutasemqassas.ticketstorm.inventory.AllocationResult;
import io.github.moutasemqassas.ticketstorm.inventory.SeatAllocationService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@WebMvcTest(SaleController.class)
class SaleControllerTest {

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private SeatAllocationService allocationService;

    private final UUID eventId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID holdId = UUID.randomUUID();
    private final UUID seat1 = UUID.randomUUID();
    private final UUID seat2 = UUID.randomUUID();

    @Test
    void confirmSale_allocated_returns201WithOrderIdAndAllocationIds() {
        UUID alloc1 = UUID.randomUUID();
        UUID alloc2 = UUID.randomUUID();
        when(allocationService.confirmSale(eq(eventId), eq(userId), any(UUID.class), eq(List.of(seat1, seat2)), eq(holdId)))
                .thenReturn(new AllocationResult.Allocated(List.of(alloc1, alloc2)));

        var response = mvc.post().uri("/api/v1/events/{eventId}/sales", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"holdId": "%s", "seatIds": ["%s", "%s"]}
                        """.formatted(holdId, seat1, seat2))
                .exchange();

        ArgumentCaptor<UUID> orderIdCaptor = ArgumentCaptor.forClass(UUID.class);
        verify(allocationService).confirmSale(eq(eventId), eq(userId), orderIdCaptor.capture(), eq(List.of(seat1, seat2)), eq(holdId));

        assertThat(response)
                .hasStatus(HttpStatus.CREATED)
                .bodyJson()
                .satisfies(json -> {
                    assertThat(json).extractingPath("$.orderId").isEqualTo(orderIdCaptor.getValue().toString());
                    assertThat(json).extractingPath("$.allocationIds")
                            .asArray()
                            .containsExactly(alloc1.toString(), alloc2.toString());
                });
    }


    @Test
    void confirmSale_holdExpiredOrInvalid_returns409HoldExpired() {
        when(allocationService.confirmSale(eq(eventId), eq(userId), any(UUID.class), eq(List.of(seat1)), eq(holdId)))
                .thenReturn(new AllocationResult.HoldExpiredOrInvalid());

        assertThat(mvc.post().uri("/api/v1/events/{eventId}/sales", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"holdId": "%s", "seatIds": ["%s"]}
                        """.formatted(holdId, seat1)))
                .hasStatus(HttpStatus.CONFLICT)
                .bodyJson()
                .extractingPath("$.type")
                .isEqualTo("/problems/hold-expired");
    }

    @Test
    void confirmSale_seatsUnavailable_returns409SeatUnavailableWithSeatIds() {
        when(allocationService.confirmSale(eq(eventId), eq(userId), any(UUID.class), eq(List.of(seat1, seat2)), eq(holdId)))
                .thenReturn(new AllocationResult.SeatsUnavailable(List.of(seat2)));

        assertThat(mvc.post().uri("/api/v1/events/{eventId}/sales", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"holdId": "%s", "seatIds": ["%s", "%s"]}
                        """.formatted(holdId, seat1, seat2)))
                .hasStatus(HttpStatus.CONFLICT)
                .bodyJson()
                .satisfies(json -> {
                    assertThat(json).extractingPath("$.type").isEqualTo("/problems/seat-unavailable");
                    assertThat(json).extractingPath("$.seatIds").asArray().containsExactly(seat2.toString());
                });
    }

    @Test
    void confirmSale_concurrencyConflict_returns409SeatUnavailableWithSeatIds() {
        when(allocationService.confirmSale(eq(eventId), eq(userId), any(UUID.class), eq(List.of(seat1)), eq(holdId)))
                .thenReturn(new AllocationResult.ConcurrencyConflict());

        assertThat(mvc.post().uri("/api/v1/events/{eventId}/sales", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"holdId": "%s", "seatIds": ["%s"]}
                        """.formatted(holdId, seat1)))
                .hasStatus(HttpStatus.CONFLICT)
                .bodyJson()
                .satisfies(json -> {
                    assertThat(json).extractingPath("$.type").isEqualTo("/problems/seat-unavailable");
                    assertThat(json).extractingPath("$.seatIds").asArray().containsExactly(seat1.toString());
                });
    }

    @Test
    void confirmSale_seatsNotFound_returns422SeatsNotFoundWithSeatIds() {
        when(allocationService.confirmSale(eq(eventId), eq(userId), any(UUID.class), eq(List.of(seat1)), eq(holdId)))
                .thenReturn(new AllocationResult.SeatsNotFound(List.of(seat1)));

        assertThat(mvc.post().uri("/api/v1/events/{eventId}/sales", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"holdId": "%s", "seatIds": ["%s"]}
                        """.formatted(holdId, seat1)))
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                .bodyJson()
                .satisfies(json -> {
                    assertThat(json).extractingPath("$.type").isEqualTo("/problems/seats-not-found");
                    assertThat(json).extractingPath("$.seatIds").asArray().containsExactly(seat1.toString());
                });
    }

    @Test
    void confirmSale_contentionTimeout_returns503LockContentionWithRetryAfter() {
        when(allocationService.confirmSale(eq(eventId), eq(userId), any(UUID.class), eq(List.of(seat1)), eq(holdId)))
                .thenReturn(new AllocationResult.ContentionTimeout());

        assertThat(mvc.post().uri("/api/v1/events/{eventId}/sales", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"holdId": "%s", "seatIds": ["%s"]}
                        """.formatted(holdId, seat1)))
                .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
                .hasHeader(HttpHeaders.RETRY_AFTER, "1")
                .bodyJson()
                .extractingPath("$.type")
                .isEqualTo("/problems/lock-contention");
    }

    @Test
    void confirmSale_redisDown_returns503ServiceUnavailable() {
        when(allocationService.confirmSale(eq(eventId), eq(userId), any(UUID.class), eq(List.of(seat1)), eq(holdId)))
                .thenThrow(new RedisConnectionFailureException("Connection refused"));

        assertThat(mvc.post().uri("/api/v1/events/{eventId}/sales", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"holdId": "%s", "seatIds": ["%s"]}
                        """.formatted(holdId, seat1)))
                .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
                .bodyJson()
                .extractingPath("$.type")
                .isEqualTo("/problems/service-unavailable");
    }

    @Test
    void confirmSale_missingHoldId_returns400() {
        assertThat(mvc.post().uri("/api/v1/events/{eventId}/sales", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"seatIds": ["%s"]}
                        """.formatted(seat1)))
                .hasStatus(HttpStatus.BAD_REQUEST);

        verifyNoInteractions(allocationService);
    }
}
