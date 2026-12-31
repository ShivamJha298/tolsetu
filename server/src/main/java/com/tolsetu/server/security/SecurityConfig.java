package com.tolsetu.server.security;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.util.StringUtils;

import tools.jackson.databind.json.JsonMapper;

/**
 * Three stateless filter chains, so an edge key and a user login can never be mixed up:
 * <ol>
 * <li>{@code POST /api/v1/captures}: only an edge device with a valid {@code X-API-Key}.</li>
 * <li>the rest of {@code /api/v1/**}: only HTTP Basic users with role OPERATOR or ADMIN (interim, until Phase 6). Cancel and the stale report are ADMIN only.</li>
 * <li>everything else: only {@code /actuator/health} is public; the rest is denied.</li>
 * </ol>
 * 401 and 403 are RFC 9457 problems.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(UsersProperties.class)
class SecurityConfig {

	@Bean
	@Order(1)
	SecurityFilterChain edgeChain(HttpSecurity http, EdgeApiKeyStore keys, JsonMapper mapper) throws Exception {
		var entryPoint = ProblemSecurityHandlers.entryPoint(mapper, "ApiKey");
		http.securityMatcher(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/v1/captures"))
			.csrf(csrf -> csrf.disable())
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> auth.anyRequest().hasAuthority(EdgeAuthentication.AUTHORITY))
			.addFilterBefore(new ApiKeyAuthenticationFilter(keys, entryPoint), AuthorizationFilter.class)
			.exceptionHandling(ex -> ex.authenticationEntryPoint(entryPoint)
				.accessDeniedHandler(ProblemSecurityHandlers.accessDenied(mapper)));
		return http.build();
	}

	@Bean
	@Order(2)
	SecurityFilterChain userChain(HttpSecurity http, JsonMapper mapper) throws Exception {
		var entryPoint = ProblemSecurityHandlers.entryPoint(mapper, "Basic realm=\"tolsetu\"");
		http.securityMatcher("/api/v1/**")
			.csrf(csrf -> csrf.disable())
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> auth
				.requestMatchers(HttpMethod.POST, "/api/v1/tickets/*/cancel")
				.hasRole("ADMIN")
				.requestMatchers(HttpMethod.GET, "/api/v1/tickets/stale")
				.hasRole("ADMIN")
				.anyRequest()
				.hasAnyRole("OPERATOR", "ADMIN"))
			.httpBasic(basic -> basic.authenticationEntryPoint(entryPoint))
			.exceptionHandling(ex -> ex.authenticationEntryPoint(entryPoint)
				.accessDeniedHandler(ProblemSecurityHandlers.accessDenied(mapper)));
		return http.build();
	}

	@Bean
	@Order(3)
	SecurityFilterChain defaultChain(HttpSecurity http, JsonMapper mapper) throws Exception {
		var entryPoint = ProblemSecurityHandlers.entryPoint(mapper, "Basic realm=\"tolsetu\"");
		http.csrf(csrf -> csrf.disable())
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> auth.requestMatchers("/actuator/health", "/actuator/health/**")
				.permitAll()
				.anyRequest()
				.denyAll())
			.httpBasic(basic -> basic.authenticationEntryPoint(entryPoint))
			.exceptionHandling(ex -> ex.authenticationEntryPoint(entryPoint)
				.accessDeniedHandler(ProblemSecurityHandlers.accessDenied(mapper)));
		return http.build();
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return PasswordEncoderFactories.createDelegatingPasswordEncoder();
	}

	/**
	 * Interim users. A blank password means the user does not exist, so with no environment variables set nobody can
	 * log in (fail closed), and Spring does not generate a password.
	 */
	@Bean
	UserDetailsService userDetailsService(UsersProperties users, PasswordEncoder encoder) {
		List<UserDetails> list = new ArrayList<>();
		if (StringUtils.hasText(users.operatorPassword())) {
			list.add(User.withUsername(users.operatorUsername())
				.password(encoder.encode(users.operatorPassword()))
				.roles("OPERATOR")
				.build());
		}
		if (StringUtils.hasText(users.adminPassword())) {
			list.add(User.withUsername(users.adminUsername())
				.password(encoder.encode(users.adminPassword()))
				.roles("ADMIN")
				.build());
		}
		return new InMemoryUserDetailsManager(list);
	}

}
