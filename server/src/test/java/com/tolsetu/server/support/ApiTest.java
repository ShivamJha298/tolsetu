package com.tolsetu.server.support;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import com.tolsetu.server.TestcontainersConfiguration;

/**
 * One shared Spring context (and so one PostgreSQL container) for the API integration tests. Keep the
 * configuration identical across tests, or every variation starts another container.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest
@AutoConfigureMockMvc
@Import({ TestcontainersConfiguration.class, TestSupportConfig.class })
@TestPropertySource(properties = {
		"tolsetu.security.users.operator-password=operator-test-password",
		"tolsetu.security.users.admin-password=admin-test-password",
		"spring.datasource.hikari.maximum-pool-size=40" })
public @interface ApiTest {

	String OPERATOR_PASSWORD = "operator-test-password";

	String ADMIN_PASSWORD = "admin-test-password";

}
