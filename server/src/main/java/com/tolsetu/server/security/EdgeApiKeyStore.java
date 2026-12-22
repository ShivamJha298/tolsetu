package com.tolsetu.server.security;

import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Looks up the weighbridge for the hash of an active (not revoked) edge key. */
@Component
class EdgeApiKeyStore {

	private final JdbcClient jdbc;

	EdgeApiKeyStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<EdgePrincipal> findActive(String keyHash) {
		return jdbc.sql("SELECT weighbridge_id, label FROM edge_api_key WHERE key_hash = :hash AND revoked_at IS NULL")
			.param("hash", keyHash)
			.query((rs, row) -> new EdgePrincipal(rs.getLong(1), rs.getString(2)))
			.optional();
	}

}
