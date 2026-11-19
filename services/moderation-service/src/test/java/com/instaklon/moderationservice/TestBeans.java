package com.instaklon.moderationservice;

import com.instaklon.events.moderation.ModerationVerdict;
import com.instaklon.moderationservice.nsfw.NsfwAssessment;
import com.instaklon.moderationservice.nsfw.NsfwChecker;
import com.instaklon.moderationservice.nsfw.RealNsfwChecker;
import com.instaklon.moderationservice.storage.MediaStorage;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Stand-ins for the two outside systems, so the tests need neither Garage nor the model. An "image" here is a byte
 * array whose first byte is the score in percent; the verdict comes from the same threshold mapping as production.
 */
@TestConfiguration(proxyBeanMethods = false)
class TestBeans {

	static final FakeStorage STORAGE = new FakeStorage();
	static final ScriptedChecker CHECKER = new ScriptedChecker();

	@Bean
	@Primary
	MediaStorage fakeStorage() {
		return STORAGE;
	}

	@Bean
	@Primary
	NsfwChecker scriptedChecker() {
		return CHECKER;
	}

	static class FakeStorage implements MediaStorage {

		private final Map<String, byte[]> objects = new ConcurrentHashMap<>();

		void put(String key, int scorePercent) {
			objects.put(key, new byte[] { (byte) scorePercent });
		}

		@Override
		public String presignedUrl(String key) {
			return "http://garage.test/instaklon-media/" + key + "?signature=fake";
		}

		@Override
		public byte[] download(String key) {
			byte[] bytes = objects.get(key);
			if (bytes == null) {
				throw new IllegalStateException("no such object: " + key);
			}
			return bytes;
		}

	}

	static class ScriptedChecker implements NsfwChecker {

		final AtomicInteger calls = new AtomicInteger();

		/** Scores at or above this many percent make the model "fail" (a 500 from the service, say). */
		volatile int failAtOrAbove = Integer.MAX_VALUE;

		@Override
		public NsfwAssessment check(byte[] image) {
			calls.incrementAndGet();
			int percent = image[0];
			if (percent >= failAtOrAbove) {
				throw new IllegalStateException("model unavailable");
			}
			double score = percent / 100.0;
			ModerationVerdict verdict = RealNsfwChecker.toVerdict(score, 0.4, 0.7);
			return new NsfwAssessment(score, verdict);
		}

		void reset() {
			calls.set(0);
			failAtOrAbove = Integer.MAX_VALUE;
		}

	}

}
