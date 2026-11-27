package com.instaklon.mediaservice.storage;

import io.minio.MinioClient;
import io.minio.http.HttpUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Two clients, as in the monolith: S3 signatures cover the Host header, so a URL for the browser cannot be made by
 * rewriting one signed for the internal address.
 */
@Configuration(proxyBeanMethods = false)
class StorageConfig {

	// The region is fixed (Garage's), which also means presigning is a local computation: that client never connects.
	private static final String REGION = "garage";

	@Bean
	@Qualifier("internalMinioClient")
	MinioClient internalMinioClient(@Value("${media.endpoint}") String endpoint, @Value("${media.access-key}") String accessKey,
			@Value("${media.secret-key}") String secretKey) {
		// The SDK's default waits minutes for a stalled server; a gRPC call has a deadline of seconds.
		return MinioClient.builder().endpoint(endpoint).credentials(accessKey, secretKey).region(REGION)
				.httpClient(HttpUtils.newDefaultHttpClient(Duration.ofSeconds(5).toMillis(), Duration.ofSeconds(30).toMillis(),
						Duration.ofSeconds(30).toMillis()))
				.build();
	}

	@Bean
	@Qualifier("presignMinioClient")
	MinioClient presignMinioClient(@Value("${media.public-endpoint}") String publicEndpoint,
			@Value("${media.access-key}") String accessKey, @Value("${media.secret-key}") String secretKey) {
		return MinioClient.builder().endpoint(publicEndpoint).credentials(accessKey, secretKey).region(REGION).build();
	}

}
