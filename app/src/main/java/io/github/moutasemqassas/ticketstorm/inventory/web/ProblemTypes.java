package io.github.moutasemqassas.ticketstorm.inventory.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

import java.net.URI;

final class ProblemTypes {
    static final URI SEAT_HELD = URI.create("/problems/seat-held");
    static final URI HOLD_LIMIT = URI.create("/problems/hold-limit");
    static final URI HOLD_EXPIRED = URI.create("/problems/hold-expired");
    static final URI SEAT_UNAVAILABLE = URI.create("/problems/seat-unavailable");
    static final URI SEATS_NOT_FOUND = URI.create("/problems/seats-not-found");
    static final URI LOCK_CONTENTION = URI.create("/problems/lock-contention");
    static final URI SERVICE_UNAVAILABLE = URI.create("/problems/service-unavailable");
    static final URI SEAT_SOLD = URI.create("/problems/seat-sold");

    private ProblemTypes() {
    }

    static ProblemDetail problem(HttpStatus status, URI type, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(type);
        problem.setTitle(title);
        return problem;
    }
}
