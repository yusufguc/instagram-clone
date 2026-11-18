package com.instaklon.gateway;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/** One Redis for the whole test run: started on first use, removed by Testcontainers' reaper at exit. */
final class SharedRedis {

	private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
			.withExposedPorts(6379);

	private SharedRedis() {
	}

	static synchronized GenericContainer<?> get() {
		if (!REDIS.isRunning()) {
			REDIS.start();
		}
		return REDIS;
	}

	static String host() {
		return get().getHost();
	}

	static int port() {
		return get().getMappedPort(6379);
	}

}
