package com.tolsetu.server.security;

import java.io.IOException;

import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Authenticates an edge device by the {@code X-API-Key} header. No header: the request continues unauthenticated
 * and the authorization step answers 401. A present but unknown or revoked key is answered 401 at once.
 * The key is hashed immediately and is never logged or put in a message.
 */
class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

	private static final int MAX_KEY_LENGTH = 200;

	private final EdgeApiKeyStore keys;

	private final AuthenticationEntryPoint entryPoint;

	ApiKeyAuthenticationFilter(EdgeApiKeyStore keys, AuthenticationEntryPoint entryPoint) {
		this.keys = keys;
		this.entryPoint = entryPoint;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String key = request.getHeader(ApiKeys.HEADER);
		if (key == null || key.isBlank()) {
			chain.doFilter(request, response);
			return;
		}
		EdgePrincipal principal = key.length() > MAX_KEY_LENGTH ? null : keys.findActive(ApiKeys.hash(key)).orElse(null);
		if (principal == null) {
			SecurityContextHolder.clearContext();
			entryPoint.commence(request, response, new BadCredentialsException("Invalid API key"));
			return;
		}
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(new EdgeAuthentication(principal));
		SecurityContextHolder.setContext(context);
		chain.doFilter(request, response);
	}

}
