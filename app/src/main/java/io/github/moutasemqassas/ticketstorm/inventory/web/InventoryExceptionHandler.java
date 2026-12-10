package io.github.moutasemqassas.ticketstorm.inventory.web;

import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {HoldController.class, SaleController.class})
class InventoryExceptionHandler {

    @ExceptionHandler({RedisConnectionFailureException.class, QueryTimeoutException.class})
    ProblemDetail handleServiceUnavailable() {
        return ProblemTypes.problem(
                HttpStatus.SERVICE_UNAVAILABLE,
                ProblemTypes.SERVICE_UNAVAILABLE,
                "Service temporarily unavailable",
                "A required backing service did not respond in time; please try again shortly"
        );
    }

}
