
CREATE TABLE inv_seats
(
    id              UUID NOT NULL DEFAULT uuidv7(),
    event_id        UUID NOT NULL,
    seat_id         UUID NOT NULL,
    status          TEXT NOT NULL DEFAULT 'AVAILABLE',
    version         BIGINT NOT NULL DEFAULT 0,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL,

    CONSTRAINT pk_inv_seats PRIMARY KEY (id),

    CONSTRAINT uq_inv_seats_event_seat
        UNIQUE (event_id, seat_id),

    CONSTRAINT ck_inv_seats_status
        CHECK (status IN ('AVAILABLE', 'SOLD'))
);

CREATE TABLE inv_seat_allocations
(
    id              UUID NOT NULL DEFAULT uuidv7(),
    event_id        UUID NOT NULL,
    seat_id         UUID NOT NULL,
    order_id        UUID NOT NULL,
    status          TEXT NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL,

    CONSTRAINT pk_inv_seat_allocations PRIMARY KEY (id),

    CONSTRAINT ck_inv_seat_allocations_status
        CHECK (status IN ('SOLD', 'REFUNDED', 'REVERSED')),

    CONSTRAINT fk_inv_seat_allocations_seat
        FOREIGN KEY (event_id, seat_id)
            REFERENCES inv_seats (event_id, seat_id)
);

CREATE UNIQUE INDEX uq_inv_seat_allocations_active
    ON inv_seat_allocations (event_id, seat_id)
    WHERE status = 'SOLD';

CREATE INDEX idx_inv_seat_allocations_order_id
    ON inv_seat_allocations (order_id);
