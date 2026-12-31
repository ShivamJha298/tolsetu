package com.tolsetu.server.ticket;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Configuration;

/** {@code tolsetu.tickets.stale-after}: the default age after which an OPEN ticket is reported as stale. */
@ConfigurationProperties("tolsetu.tickets")
record TicketProperties(@DefaultValue("PT24H") Duration staleAfter) {

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(TicketProperties.class)
	static class Registration {

	}

}
