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
