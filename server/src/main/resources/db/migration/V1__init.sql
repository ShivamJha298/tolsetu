-- TolSetu V1: revised schema (review fixes 1-7)
-- Rules: captures are immutable facts; tickets point at captures; net weight is derived.
-- Plate correction: edit weighing_ticket.vehicle_no while OPEN or CLOSED, with an audit_log row (app-enforced); never when CANCELLED.
-- Cancelling a ticket permanently consumes its linked captures (capture_id is UNIQUE and links freeze). plate_detected: the app stores NULL for reads that fail the regex.

CREATE TABLE weighbridge (
    id    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code  VARCHAR(30)  NOT NULL UNIQUE,
    name  VARCHAR(100) NOT NULL
);

-- Facts reported by the edge agent. Only photo_key may change after insert.
CREATE TABLE weight_capture (
    event_id          UUID         PRIMARY KEY,
    weighbridge_id    BIGINT       NOT NULL REFERENCES weighbridge(id),
    weight_kg         INTEGER      NOT NULL CHECK (weight_kg > 0 AND weight_kg <= 200000),
    captured_at       TIMESTAMPTZ  NOT NULL,
    received_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    plate_detected    VARCHAR(15)  CHECK (plate_detected ~ '^[A-Z0-9]{6,15}$'),
    plate_confidence  NUMERIC(4,3) CHECK (plate_confidence BETWEEN 0 AND 1),
    source_frame      VARCHAR(200),             -- raw indicator frame; NULL until Phase 4
    photo_key         VARCHAR(255),             -- filled later by PUT .../photo
    payload_hash      CHAR(64)     NOT NULL CHECK (payload_hash ~ '^[0-9a-f]{64}$')
                                               -- sha-256 of the immutable fields; photo_key excluded
);

CREATE FUNCTION weight_capture_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'weight_capture rows cannot be deleted';
    END IF;
    IF (NEW.event_id, NEW.weighbridge_id, NEW.weight_kg, NEW.captured_at, NEW.received_at,
        NEW.plate_detected, NEW.plate_confidence, NEW.source_frame, NEW.payload_hash)
       IS DISTINCT FROM
       (OLD.event_id, OLD.weighbridge_id, OLD.weight_kg, OLD.captured_at, OLD.received_at,
        OLD.plate_detected, OLD.plate_confidence, OLD.source_frame, OLD.payload_hash) THEN
        RAISE EXCEPTION 'weight_capture is immutable (only photo_key may change)';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_weight_capture_guard
    BEFORE UPDATE OR DELETE ON weight_capture
    FOR EACH ROW EXECUTE FUNCTION weight_capture_guard();

CREATE TABLE weighing_ticket (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    weighbridge_id  BIGINT      NOT NULL REFERENCES weighbridge(id),
    vehicle_no      VARCHAR(15) NOT NULL CHECK (vehicle_no ~ '^[A-Z0-9]{6,15}$'),
                                -- normalised once in the application: uppercase, no spaces or hyphens
    status          VARCHAR(10) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','CLOSED','CANCELLED')),
    opened_at       TIMESTAMPTZ NOT NULL,
    closed_at       TIMESTAMPTZ,
    cancelled_at    TIMESTAMPTZ,
    version         BIGINT      NOT NULL DEFAULT 0,   -- JPA @Version: optimistic lock on close
    CHECK (
        (status = 'OPEN'      AND closed_at IS NULL     AND cancelled_at IS NULL) OR
        (status = 'CLOSED'    AND closed_at IS NOT NULL AND cancelled_at IS NULL) OR
        (status = 'CANCELLED' AND cancelled_at IS NOT NULL)   -- a closed ticket keeps closed_at when cancelled
    )
);

-- at most one open ticket per vehicle per weighbridge
CREATE UNIQUE INDEX ux_open_ticket
    ON weighing_ticket (weighbridge_id, vehicle_no) WHERE status = 'OPEN';
-- stale-ticket sweep: find OPEN tickets older than N hours
CREATE INDEX ix_open_ticket_age ON weighing_ticket (opened_at) WHERE status = 'OPEN';
CREATE INDEX ix_ticket_vehicle  ON weighing_ticket (vehicle_no, opened_at DESC);

-- a capture belongs to at most one ticket, in position 1 or 2
CREATE TABLE ticket_capture (
    ticket_id   BIGINT   NOT NULL REFERENCES weighing_ticket(id),
    seq         SMALLINT NOT NULL CHECK (seq IN (1, 2)),
    capture_id  UUID     NOT NULL UNIQUE REFERENCES weight_capture(event_id),
    PRIMARY KEY (ticket_id, seq)
);

-- links may change only while the ticket is OPEN, and capture and ticket must share a weighbridge
CREATE FUNCTION ticket_capture_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    t_status VARCHAR(10);
    t_wb     BIGINT;
    c_wb     BIGINT;
BEGIN
    IF TG_OP = 'DELETE' THEN
        SELECT status INTO t_status FROM weighing_ticket WHERE id = OLD.ticket_id FOR SHARE;
        IF t_status IS DISTINCT FROM 'OPEN' THEN
            RAISE EXCEPTION 'ticket % is not OPEN: its capture links are frozen', OLD.ticket_id;
        END IF;
        RETURN OLD;
    END IF;
    SELECT status, weighbridge_id INTO t_status, t_wb FROM weighing_ticket WHERE id = NEW.ticket_id FOR SHARE;
    IF t_status IS DISTINCT FROM 'OPEN' THEN
        RAISE EXCEPTION 'ticket % is not OPEN: its capture links are frozen', NEW.ticket_id;
    END IF;
    SELECT weighbridge_id INTO c_wb FROM weight_capture WHERE event_id = NEW.capture_id;
    IF c_wb IS DISTINCT FROM t_wb THEN
        RAISE EXCEPTION 'capture % and ticket % belong to different weighbridges', NEW.capture_id, NEW.ticket_id;
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_ticket_capture_guard
    BEFORE INSERT OR UPDATE OR DELETE ON ticket_capture
    FOR EACH ROW EXECUTE FUNCTION ticket_capture_guard();

-- vehicle_no is correctable while OPEN or CLOSED (weights stay untouched; the app writes an audit_log row); never once CANCELLED
CREATE FUNCTION ticket_vehicle_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.vehicle_no IS DISTINCT FROM OLD.vehicle_no AND OLD.status = 'CANCELLED' THEN
        RAISE EXCEPTION 'vehicle_no of a % ticket cannot be changed', OLD.status;
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_ticket_vehicle_guard
    BEFORE UPDATE ON weighing_ticket
    FOR EACH ROW EXECUTE FUNCTION ticket_vehicle_guard();

-- a CLOSED ticket must have exactly two linked captures (checked at commit)
CREATE FUNCTION ticket_closed_needs_two() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status = 'CLOSED'
       AND (SELECT count(*) FROM ticket_capture WHERE ticket_id = NEW.id) <> 2 THEN
        RAISE EXCEPTION 'ticket % cannot be CLOSED without two linked captures', NEW.id;
    END IF;
    RETURN NULL;
END $$;

CREATE CONSTRAINT TRIGGER trg_ticket_closed_needs_two
    AFTER INSERT OR UPDATE ON weighing_ticket
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ticket_closed_needs_two();

-- net weight is derived, never stored
CREATE VIEW ticket_summary AS
SELECT t.id, t.weighbridge_id, t.vehicle_no, t.status,
       t.opened_at, t.closed_at, t.cancelled_at,
       c1.weight_kg AS first_weight_kg,
       c2.weight_kg AS second_weight_kg,
       abs(c1.weight_kg - c2.weight_kg) AS net_weight_kg
FROM weighing_ticket t
LEFT JOIN ticket_capture k1 ON k1.ticket_id = t.id AND k1.seq = 1
LEFT JOIN weight_capture c1 ON c1.event_id = k1.capture_id
LEFT JOIN ticket_capture k2 ON k2.ticket_id = t.id AND k2.seq = 2
LEFT JOIN weight_capture c2 ON c2.event_id = k2.capture_id;

CREATE INDEX ix_capture_time ON weight_capture (weighbridge_id, captured_at DESC);

-- every correction, cancellation or admin close lands here with a reason
CREATE TABLE audit_log (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ticket_id  BIGINT       NOT NULL REFERENCES weighing_ticket(id),
    action     VARCHAR(30)  NOT NULL,
    old_value  VARCHAR(100),
    new_value  VARCHAR(100),
    reason     VARCHAR(255) NOT NULL,
    actor      VARCHAR(100) NOT NULL,
    at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- audit_log is append-only
CREATE FUNCTION audit_log_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only';
END $$;

CREATE TRIGGER trg_audit_log_append_only
    BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_append_only();
