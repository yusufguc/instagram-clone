package com.instaklon.moderationservice.nsfw;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.instaklon.events.moderation.ModerationVerdict;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Asks the nsfw-model service (services/nsfw-model, ADR-0004) for an
 * unsafe_score and maps it to a verdict. If the service is down this throws,
 * so the Kafka listener fails (retried, then dead-lettered) and no verdict is
 * announced: the post stays PENDING in core-service rather than being published unchecked.
 */
@Component
@Profile("!test")
public class RealNsfwChecker implements NsfwChecker {

	private record ClassifyResponse(@JsonProperty("unsafe_score") double unsafeScore) {
	}

	private final RestClient restClient;
	private final double flaggedThreshold;
	private final double rejectedThreshold;

	public RealNsfwChecker(
			@Value("${moderation.nsfw.url}") String url,
			@Value("${moderation.nsfw.flagged-threshold}") double flaggedThreshold,
			@Value("${moderation.nsfw.rejected-threshold}") double rejectedThreshold) {
		// HTTP/1.1 forced: the JDK client otherwise sends an h2c upgrade on plain
		// http, which uvicorn rejects and then drops the multipart body (422).
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
				HttpClient.newBuilder()
						.version(HttpClient.Version.HTTP_1_1)
						.connectTimeout(Duration.ofSeconds(5))
						.build());
		requestFactory.setReadTimeout(Duration.ofSeconds(15));
		this.restClient = RestClient.builder().baseUrl(url).requestFactory(requestFactory).build();
		this.flaggedThreshold = flaggedThreshold;
		this.rejectedThreshold = rejectedThreshold;
	}

	@Override
	public NsfwAssessment check(byte[] image) {
		MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
		body.add("image", new ByteArrayResource(image) {
			@Override
			public String getFilename() {
				return "image";
			}
		});

		ClassifyResponse response = restClient.post()
				.uri("/classify")
				.body(body)
				.retrieve()
				.body(ClassifyResponse.class);

		double score = response.unsafeScore();
		return new NsfwAssessment(score, toVerdict(score, flaggedThreshold, rejectedThreshold));
	}

	public static ModerationVerdict toVerdict(double score, double flaggedThreshold, double rejectedThreshold) {
		if (score >= rejectedThreshold) {
			return ModerationVerdict.REJECTED;
		}
		if (score >= flaggedThreshold) {
			return ModerationVerdict.FLAGGED;
		}
		return ModerationVerdict.SAFE;
	}

}
