package com.instaklon.common;

import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;

import java.time.Duration;

@Configuration
@EnableCaching
public class CacheConfig implements CachingConfigurer {

	// Short TTL: nothing in the app can currently change a user's email or
	// password after registration, so staleness risk is near zero — this
	// just bounds it in case that changes later.
	private static final Duration USER_CACHE_TTL = Duration.ofSeconds(60);

	// The cache is only a shortcut to what Postgres already holds, so a cache that cannot be read or written (Redis
	// down, an entry that cannot be decoded) counts as a miss instead of failing the request.
	@Override
	public CacheErrorHandler errorHandler() {
		return new CacheErrorHandler() {
			@Override
			public void handleCacheGetError(RuntimeException e, Cache cache, Object key) {
				RedisFailures.report("reading cache " + cache.getName(), e);
			}

			@Override
			public void handleCachePutError(RuntimeException e, Cache cache, Object key, Object value) {
				RedisFailures.report("writing cache " + cache.getName(), e);
			}

			@Override
			public void handleCacheEvictError(RuntimeException e, Cache cache, Object key) {
				RedisFailures.report("evicting from cache " + cache.getName(), e);
			}

			@Override
			public void handleCacheClearError(RuntimeException e, Cache cache) {
				RedisFailures.report("clearing cache " + cache.getName(), e);
			}
		};
	}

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
		return builder -> builder.withCacheConfiguration("authUsersByEmail",
				RedisCacheConfiguration.defaultCacheConfig()
						.entryTtl(USER_CACHE_TTL)
						.serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(serializer)));
	}

}
