package com.tolsetu.server.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Interim operator and admin logins until real login arrives in Phase 6. Passwords come from the environment
 * (see application.yaml); a blank password means that user does not exist, so nothing is reachable by default.
 * {@link #toString()} never shows a password.
 */
@ConfigurationProperties("tolsetu.security.users")
record UsersProperties(@DefaultValue("operator") String operatorUsername, @DefaultValue("") String operatorPassword,
		@DefaultValue("admin") String adminUsername, @DefaultValue("") String adminPassword) {

	@Override
	public String toString() {
		return "UsersProperties[operatorUsername=" + operatorUsername + ", adminUsername=" + adminUsername + "]";
	}

}
