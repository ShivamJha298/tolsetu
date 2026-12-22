package com.tolsetu.server.security;

import java.util.List;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** Authentication of a verified edge API key. The key itself is never kept: credentials are null. */
final class EdgeAuthentication extends AbstractAuthenticationToken {

	static final String AUTHORITY = "ROLE_EDGE";

	private final EdgePrincipal principal;

	EdgeAuthentication(EdgePrincipal principal) {
		super(List.of(new SimpleGrantedAuthority(AUTHORITY)));
		this.principal = principal;
		setAuthenticated(true);
	}

	@Override
	public Object getCredentials() {
		return null;
	}

	@Override
	public Object getPrincipal() {
		return principal;
	}

}
