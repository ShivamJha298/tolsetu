package com.tolsetu.edge.stability;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StabilityConfig.class)
class StabilityConfiguration {

	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}

	@Bean
	StabilityDetector stabilityDetector(StabilityConfig config, Clock clock) {
		return new StabilityDetector(config, clock);
	}

}
