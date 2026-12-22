package com.tolsetu.server.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Development convenience, active only in the {@code dev} profile: stores the hash of the key in the
 * {@code TOLSETU_DEV_EDGE_KEY} environment variable for the dev weighbridge, creating that weighbridge if needed.
 * Production keys are issued by hand (see docs). The key and its hash are never logged.
 */
@Component
@Profile("dev")
class DevEdgeKeyProvisioner implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(DevEdgeKeyProvisioner.class);

	private final JdbcClient jdbc;

	private final String key;

	private final String weighbridgeCode;

	DevEdgeKeyProvisioner(JdbcClient jdbc, @Value("${tolsetu.dev.edge-key:}") String key,
			@Value("${tolsetu.dev.weighbridge-code:WB1}") String weighbridgeCode) {
		this.jdbc = jdbc;
		this.key = key;
		this.weighbridgeCode = weighbridgeCode;
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		if (!StringUtils.hasText(key)) {
			log.info("TOLSETU_DEV_EDGE_KEY is not set: no dev edge key provisioned");
			return;
		}
		if (key.length() < ApiKeys.MIN_SUPPLIED_LENGTH) {
			throw new IllegalStateException(
					"TOLSETU_DEV_EDGE_KEY must be at least " + ApiKeys.MIN_SUPPLIED_LENGTH + " characters");
		}
		jdbc.sql("INSERT INTO weighbridge (code, name) VALUES (:code, :code) ON CONFLICT (code) DO NOTHING")
			.param("code", weighbridgeCode)
			.update();
		int added = jdbc.sql("""
				INSERT INTO edge_api_key (weighbridge_id, key_hash, label)
				SELECT w.id, :hash, 'dev' FROM weighbridge w WHERE w.code = :code
				ON CONFLICT (key_hash) DO NOTHING
				""")
			.param("hash", ApiKeys.hash(key))
			.param("code", weighbridgeCode)
			.update();
		log.info("Dev edge key for weighbridge {} {}", weighbridgeCode, added == 1 ? "provisioned" : "already present");
	}

}
