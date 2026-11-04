package com.instaklon.media;

import io.minio.MinioClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@Configuration
public class MediaConfig {

	@Bean
	@Primary
	public MinioClient minioClient(
			@Value("${media.endpoint}") String endpoint,
			@Value("${media.access-key}") String accessKey,
			@Value("${media.secret-key}") String secretKey) {
		return MinioClient.builder()
				.endpoint(endpoint)
				.credentials(accessKey, secretKey)
				.region("garage")
				.build();
	}

	// The SDK's default waits minutes for a stalled storage server; a request thread (an upload, or the cleanup after a
	// failed one) must not be held that long.
	private static okhttp3.OkHttpClient boundedHttpClient() {
		return io.minio.http.HttpUtils.newDefaultHttpClient(
				java.time.Duration.ofSeconds(5).toMillis(), java.time.Duration.ofSeconds(30).toMillis(),
				java.time.Duration.ofSeconds(30).toMillis());
	}

	// Signs URLs for the address the *client* will use. S3 signatures cover the
	// Host header, so the URL can't just be rewritten afterwards. Presigning is
	// a local computation (region is fixed), so this client never connects.
	@Bean
	public MinioClient presignMinioClient(
			@Value("${media.public-endpoint}") String publicEndpoint,
			@Value("${media.access-key}") String accessKey,
			@Value("${media.secret-key}") String secretKey) {
		return MinioClient.builder()
				.endpoint(publicEndpoint)
				.credentials(accessKey, secretKey)
				.region("garage")
				.build();
	}

}
