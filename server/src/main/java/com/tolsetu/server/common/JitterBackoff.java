package com.tolsetu.server.common;

import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Component;

/** A short random pause (10 to 40 ms) so two colliding requests do not retry in lockstep. */
@Component
class JitterBackoff implements RetryPolicy.Backoff {

	@Override
	public void pause(int attempt) {
		try {
			Thread.sleep(ThreadLocalRandom.current().nextLong(10, 41));
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

}
