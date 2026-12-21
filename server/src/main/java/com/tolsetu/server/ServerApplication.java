package com.tolsetu.server;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class ServerApplication {

	public static void main(String[] args) {
		// The PostgreSQL driver sends the JVM default zone at connect time; legacy names such as
		// Asia/Calcutta are rejected by PostgreSQL 18. Timestamps are UTC, so pin the JVM to UTC.
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
		SpringApplication.run(ServerApplication.class, args);
	}

}
