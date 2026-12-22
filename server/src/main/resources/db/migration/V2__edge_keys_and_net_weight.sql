-- TolSetu V2 (Phase 2a). V1 is applied and is never edited.
-- 1. Edge API keys: one revocable key per edge device. Only the SHA-256 hash of a key is stored.
-- 2. An index for listing a ticket's audit rows.
-- 3. ticket_summary shows a net weight only for CLOSED tickets, so a cancelled ticket cannot leak a
--    net weight into billing reports. Same columns and types as V1; first and second weights stay visible.

CREATE TABLE edge_api_key (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    weighbridge_id  BIGINT       NOT NULL REFERENCES weighbridge(id),
    key_hash        CHAR(64)     NOT NULL UNIQUE CHECK (key_hash ~ '^[0-9a-f]{64}$'),
                                 -- sha-256 (lowercase hex) of a 32-byte random key; the key itself is never stored
    label           VARCHAR(100) NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    revoked_at      TIMESTAMPTZ
);

CREATE INDEX ix_edge_api_key_weighbridge ON edge_api_key (weighbridge_id);

CREATE INDEX ix_audit_ticket ON audit_log (ticket_id, at);

CREATE OR REPLACE VIEW ticket_summary AS
SELECT t.id, t.weighbridge_id, t.vehicle_no, t.status,
       t.opened_at, t.closed_at, t.cancelled_at,
       c1.weight_kg AS first_weight_kg,
       c2.weight_kg AS second_weight_kg,
       CASE WHEN t.status = 'CLOSED' THEN abs(c1.weight_kg - c2.weight_kg) END AS net_weight_kg
FROM weighing_ticket t
LEFT JOIN ticket_capture k1 ON k1.ticket_id = t.id AND k1.seq = 1
LEFT JOIN weight_capture c1 ON c1.event_id = k1.capture_id
LEFT JOIN ticket_capture k2 ON k2.ticket_id = t.id AND k2.seq = 2
LEFT JOIN weight_capture c2 ON c2.event_id = k2.capture_id;
