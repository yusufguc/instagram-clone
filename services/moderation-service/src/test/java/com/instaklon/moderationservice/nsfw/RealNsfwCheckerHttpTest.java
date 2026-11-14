package com.instaklon.moderationservice.nsfw;

import com.instaklon.events.moderation.ModerationVerdict;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Exercises RealNsfwChecker's actual HTTP call against the real model
 * service, built from services/nsfw-model. The unit test next to it only
 * covers the threshold mapping; this one would catch wire-level regressions
 * such as the HTTP/2 upgrade that made uvicorn drop the multipart body.
 */
@Testcontainers
class RealNsfwCheckerHttpTest {

	@Container
	static GenericContainer<?> model = new GenericContainer<>(
			new ImageFromDockerfile("instaklon-nsfw-model-test", false)
					.withFileFromPath(".", Path.of("services/nsfw-model")))
			.withExposedPorts(8001)
			.waitingFor(Wait.forHttp("/health").forPort(8001));

	private RealNsfwChecker checker() {
		return new RealNsfwChecker("http://" + model.getHost() + ":" + model.getMappedPort(8001), 0.4, 0.7);
	}

	private byte[] plainPng() throws IOException {
		BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

	@Test
	void aPlainImageComesBackSafeThroughTheRealService() throws IOException {
		assertThat(checker().check(plainPng()).verdict()).isEqualTo(ModerationVerdict.SAFE);
	}

	@Test
	void undecodableBytesSurfaceAs400InsteadOfBeingTreatedAsSafe() {
		byte[] notAnImage = "definitely not an image".getBytes(StandardCharsets.UTF_8);

		assertThatThrownBy(() -> checker().check(notAnImage))
				.isInstanceOfSatisfying(HttpClientErrorException.class,
						e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
	}

}
