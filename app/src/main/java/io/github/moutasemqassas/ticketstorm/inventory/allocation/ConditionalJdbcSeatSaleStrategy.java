package io.github.moutasemqassas.ticketstorm.inventory.allocation;

import io.github.moutasemqassas.ticketstorm.inventory.AllocationResult;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import java.sql.SQLException;

import java.util.*;
import java.util.stream.Collectors;

final class ConditionalJdbcSeatSaleStrategy implements SeatSaleStrategy {

    private final NamedParameterJdbcTemplate jdbcTemplate;
    /** PostgreSQL SQLSTATE for lock_not_available (raised when lock_timeout expires). */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    // language=SQL
    private static final String SELL_SEATS_SQL =
            """
            WITH locked AS MATERIALIZED(
            SELECT id, event_id, seat_id
            FROM inv_seats
            WHERE event_id = :event_id
                AND seat_id IN (:seat_ids)
                AND status = 'AVAILABLE'
            ORDER BY seat_id ASC
            FOR UPDATE
            ),
            claimed AS (
                UPDATE inv_seats s
                SET status = 'SOLD', version = s.version + 1, updated_at = statement_timestamp()
                FROM locked l
                WHERE s.id = l.id
                RETURNING s.event_id, s.seat_id
            )
            INSERT INTO inv_seat_allocations (event_id, seat_id, order_id, status, created_at, updated_at)
            SELECT event_id, seat_id, :order_id, 'SOLD', statement_timestamp(), statement_timestamp()
            FROM claimed
            RETURNING id, seat_id
            """;

    ConditionalJdbcSeatSaleStrategy(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private record AllocationRow(UUID allocationId, UUID seatId) {}



    @Override
    public AllocationResult sell(UUID eventId, UUID orderId, Collection<UUID> seatIds) {

        var params = new MapSqlParameterSource()
                .addValue("event_id", eventId)
                .addValue("seat_ids", seatIds)
                .addValue("order_id", orderId);

        List<AllocationRow> allocations;
        try {
            allocations = jdbcTemplate.query(
                    SELL_SEATS_SQL,
                    params,
                    (rs, rowNum) -> new AllocationRow(
                            rs.getObject("id", UUID.class),
                            rs.getObject("seat_id", UUID.class)
                    )
            );
        } catch (DataAccessException e) {
            throw translateLockTimeout(e);
        }

        Set<UUID> claimedSeatIds = allocations.stream()
                .map(AllocationRow::seatId)
                .collect(Collectors.toSet());

        Set<UUID> unclaimedSeatIds = new HashSet<>(seatIds);
        unclaimedSeatIds.removeAll(claimedSeatIds);

        if (!unclaimedSeatIds.isEmpty()) {

            Set<UUID> existingSeatIds = new HashSet<>(
                    jdbcTemplate.query(
                            """
                            SELECT seat_id
                            FROM inv_seats
                            WHERE event_id = :event_id
                              AND seat_id IN (:seat_ids)
                            """,
                            new MapSqlParameterSource()
                                    .addValue("event_id", eventId)
                                    .addValue("seat_ids", unclaimedSeatIds),
                            (rs, rowNum) -> rs.getObject("seat_id", UUID.class)
                    )
            );

            Set<UUID> missingSeatIds = new HashSet<>(unclaimedSeatIds);
            missingSeatIds.removeAll(existingSeatIds);

            if (!missingSeatIds.isEmpty()) {
                return new AllocationResult.SeatsNotFound(
                        List.copyOf(missingSeatIds)
                );
            }

            return new AllocationResult.SeatsUnavailable(
                    List.copyOf(existingSeatIds)
            );
        }

        return new AllocationResult.Allocated(
                allocations.stream()
                        .map(AllocationRow::allocationId)
                        .toList()
        );
    }

    /**
     * JdbcTemplate does not map PostgreSQL's lock timeout (55P03) to Spring's lock exceptions,
     * so this adapter does it, as Hibernate does for the JPA strategies.
     */
    private static DataAccessException translateLockTimeout(DataAccessException e) {
        if (e.getMostSpecificCause() instanceof SQLException sqlException
                && LOCK_NOT_AVAILABLE.equals(sqlException.getSQLState())) {
            return new CannotAcquireLockException("Timed out waiting for a seat row lock", e);
        }
        return e;
    }
}
