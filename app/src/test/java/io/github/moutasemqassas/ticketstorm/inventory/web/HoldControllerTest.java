package io.github.moutasemqassas.ticketstorm.inventory.web;

import io.github.moutasemqassas.ticketstorm.inventory.ClaimResult;
import io.github.moutasemqassas.ticketstorm.inventory.SeatHoldService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import java.util.stream.Collectors;
import java.util.stream.Stream;


import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@WebMvcTest(HoldController.class)
class HoldControllerTest {

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private SeatHoldService holdService;

    private final UUID eventId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID seat1 = UUID.randomUUID();
    private final UUID seat2 = UUID.randomUUID();

    @Test
    void claimHold_claimed_returns201WithHoldIdAndExpiresAt() {
        UUID holdId = UUID.randomUUID();
        Instant expiresAt = Instant.parse("2026-12-10T12:00:00Z");
        when(holdService.claim(eventId, userId, List.of(seat1, seat2)))
                .thenReturn(new ClaimResult.Claimed(holdId, expiresAt));

        assertThat(mvc.post().uri("/api/v1/events/{eventId}/holds", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"seatIds": ["%s", "%s"]}
                        """.formatted(seat1, seat2)))
                .hasStatus(HttpStatus.CREATED)
                .bodyJson()
                .satisfies(json -> {
                    assertThat(json).extractingPath("$.holdId").isEqualTo(holdId.toString());
                    assertThat(json).extractingPath("$.expiresAt").isEqualTo(expiresAt.toString());
                });
    }

    @Test
    void claimHold_seatsAlreadyHeld_returns409WithSeatHeldProblem() {
        when(holdService.claim(eventId, userId, List.of(seat1)))
                .thenReturn(new ClaimResult.SeatTaken(seat1));

        assertThat(mvc.post().uri("/api/v1/events/{eventId}/holds", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"seatIds": ["%s"]}
                        """.formatted(seat1)))
                .hasStatus(HttpStatus.CONFLICT)
                .bodyJson()
                .satisfies(json -> {
                    assertThat(json).extractingPath("$.type").isEqualTo("/problems/seat-held");
                    assertThat(json).extractingPath("$.seatId").isEqualTo(seat1.toString());
                });
    }

    @Test
    void claimHold_limitExceeded_returns409WithHoldLimitProblem() {
        when(holdService.claim(eventId, userId, List.of(seat1, seat2)))
                .thenReturn(new ClaimResult.LimitExceeded(1));

        assertThat(mvc.post().uri("/api/v1/events/{eventId}/holds", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"seatIds": ["%s", "%s"]}
                        """.formatted(seat1, seat2)))
                .hasStatus(HttpStatus.CONFLICT)
                .bodyJson()
                .satisfies(json -> {
                    assertThat(json).extractingPath("$.type").isEqualTo("/problems/hold-limit");
                    assertThat(json).extractingPath("$.remaining").isEqualTo(1);
                });
    }

    @Test
    void claimHold_redisDown_returns503ServiceUnavailable() {
        when(holdService.claim(eventId, userId, List.of(seat1)))
                .thenThrow(new RedisConnectionFailureException("Connection refused"));

        assertThat(mvc.post().uri("/api/v1/events/{eventId}/holds", eventId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"seatIds": ["%s"]}
                        """.formatted(seat1)))
                .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
                .bodyJson()
                .extractingPath("$.type")
                .isEqualTo("/problems/service-unavailable");
    }

    @Test
    void releaseHold_validRequest_returns204() {
        UUID holdId = UUID.randomUUID();

        assertThat(mvc.post().uri("/api/v1/events/{eventId}/holds/{holdId}/release", eventId, holdId)
                .header("X-User-Id", userId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"seatIds": ["%s", "%s"]}
                        """.formatted(seat1, seat2)))
                .hasStatus(HttpStatus.NO_CONTENT);

        verify(holdService).release(eventId, userId, List.of(seat1, seat2), holdId);
    }

    record InvalidClaimCase(String description, String userIdHeader, String body) {
        @Override
        public String toString() {
            return description;
        }
    }

    static Stream<InvalidClaimCase> invalidClaimInputs() {
        UUID userId = UUID.randomUUID();
        UUID seat1 = UUID.randomUUID();
        String validBody = """
                {"seatIds": ["%s"]}
                """.formatted(seat1);
        String elevenSeatsJson = IntStream.range(0, 11)
                .mapToObj(i -> "\"" + UUID.randomUUID() + "\"")
                .collect(Collectors.joining(","));

        return Stream.of(
                new InvalidClaimCase("missing X-User-Id header", null, validBody),
                new InvalidClaimCase("malformed X-User-Id UUID", "not-a-uuid", validBody),
                new InvalidClaimCase("empty seatIds list", userId.toString(), """
                        {"seatIds": []}
                        """),
                new InvalidClaimCase("null element in seatIds", userId.toString(), """
                        {"seatIds": [null]}
                        """),
                new InvalidClaimCase("duplicate seatIds", userId.toString(), """
                        {"seatIds": ["%s", "%s"]}
                        """.formatted(seat1, seat1)),
                new InvalidClaimCase("more than 10 seats", userId.toString(),
                        "{\"seatIds\": [" + elevenSeatsJson + "]}")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidClaimInputs")
    void claimHold_invalidInput_returns400ProblemDetails(InvalidClaimCase testCase) {
        var request = mvc.post().uri("/api/v1/events/{eventId}/holds", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(testCase.body());
        if (testCase.userIdHeader() != null) {
            request = request.header("X-User-Id", testCase.userIdHeader());
        }

        assertThat(request)
                .hasStatus(HttpStatus.BAD_REQUEST)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);

        verifyNoInteractions(holdService);
    }

}
