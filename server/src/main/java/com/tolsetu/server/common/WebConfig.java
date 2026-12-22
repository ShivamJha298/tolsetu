package com.tolsetu.server.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class WebConfig {

	/** Cap for request bodies on /api/v1/**: a capture payload is under 1 KB, so 8 KB is generous. */
	@Bean
	FilterRegistrationBean<BodySizeLimitFilter> bodySizeLimitFilter(JsonMapper mapper,
			@Value("${tolsetu.api.max-body-bytes:8192}") long maxBodyBytes) {
		FilterRegistrationBean<BodySizeLimitFilter> registration = new FilterRegistrationBean<>(
				new BodySizeLimitFilter(maxBodyBytes, mapper));
		registration.addUrlPatterns("/api/v1/*");
		registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
		return registration;
	}

}
