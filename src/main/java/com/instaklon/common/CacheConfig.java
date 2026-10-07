package com.instaklon.common;

import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;

import java.time.Duration;

@Configuration
@EnableCaching
public class CacheConfig {

	// Short TTL: nothing in the app can currently change a user's email or
	// password after registration, so staleness risk is near zero — this
	// just bounds it in case that changes later.
	private static final Duration USER_CACHE_TTL = Duration.ofSeconds(60);

	@Bean
	public RedisCacheManagerBuilderCustomizer userCacheCustomizer() {
		// The no-arg constructor's internal ObjectMapper already has the
		// polymorphic type info (@class) needed to deserialize back into a
		// concrete User instead of a LinkedHashMap — .configure() only adds
		// the Instant support it's missing, without disturbing that setup.
		// (Passing a fully custom ObjectMapper into the other constructor
		// skips that polymorphic-typing activation entirely.)
		var serializer = new GenericJackson2JsonRedisSerializer()
				.configure(objectMapper -> objectMapper.registerModule(new JavaTimeModule()));
		return builder -> builder.withCacheConfiguration("usersByEmail",
				RedisCacheConfiguration.defaultCacheConfig()
						.entryTtl(USER_CACHE_TTL)
						.serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(serializer)));
	}

}
