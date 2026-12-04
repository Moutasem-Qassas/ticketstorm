CREATE TABLE cat_events
(
    id              UUID NOT NULL DEFAULT uuidv7(),
    name            TEXT NOT NULL,
    status          TEXT NOT NULL DEFAULT 'DRAFT',
    starts_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    sale_opens_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    sale_closes_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    version         BIGINT NOT NULL DEFAULT 0,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL,

    CONSTRAINT pk_cat_events
        PRIMARY KEY (id),

    CONSTRAINT ck_cat_events_status
        CHECK ( status IN ('DRAFT', 'PUBLISHED')),

    CONSTRAINT ck_cat_events_sale_window
        CHECK ( sale_opens_at < sale_closes_at
                    AND sale_closes_at <= starts_at)

);

CREATE TABLE cat_seats
(
    id              UUID NOT NULL DEFAULT uuidv7(),
    event_id        UUID NOT NULL,
    section         TEXT NOT NULL,
    row_label       TEXT NOT NULL,
    seat_number     TEXT NOT NULL,

    CONSTRAINT pk_cat_seats
        PRIMARY KEY (id),

    CONSTRAINT fk_cat_seats_event
        FOREIGN KEY (event_id) REFERENCES cat_events(id),

    CONSTRAINT uq_cat_seats_event_position
        UNIQUE (event_id,section,row_label,seat_number)
);