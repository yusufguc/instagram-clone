package com.instaklon.media;

import io.minio.MinioClient;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MediaServicePresignTest {

	private static MinioClient client(String endpoint) {
		return MinioClient.builder()
				.endpoint(endpoint)
				.credentials("access", "secret")
				.region("garage")
				.build();
	}

	@Test
	void presignedUrlsUseThePublicEndpointNotTheInternalOne() {
		MediaService service = new MediaService(
				client("http://garage:3900"), client("http://localhost:3900"), "instaklon-media");

		String url = service.presignedUrl("posts/a.png");

		assertThat(url).startsWith("http://localhost:3900/instaklon-media/posts/a.png?");
		assertThat(url).contains("X-Amz-Signature=");
		assertThat(url).doesNotContain("garage:3900");
	}

}
