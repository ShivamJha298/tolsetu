package com.tolsetu.server.audit;

import java.time.Instant;

/** Read model of one audit_log row. */
public record AuditEntry(String action, String oldValue, String newValue, String reason, String actor, Instant at) {
}
