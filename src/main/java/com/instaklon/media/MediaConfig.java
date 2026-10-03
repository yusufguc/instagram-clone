package com.instaklon.media;

import io.minio.MinioClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MediaConfig {

	@Bean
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

}
