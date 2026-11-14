package com.instaklon.moderation;

import com.instaklon.events.Topics;
import com.instaklon.media.MediaService;
import com.instaklon.notification.NotificationPublisher;
import com.instaklon.events.notification.NotificationType;
import com.instaklon.events.notification.NotificationEvent;
import com.instaklon.post.Post;
import com.instaklon.post.PostRepository;
import com.instaklon.post.PostService;
import com.instaklon.post.PostStatus;
import com.instaklon.events.post.PostUploadedEvent;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class PostModerationConsumer {

	private final PostRepository postRepository;
	private final NsfwChecker nsfwChecker;
	private final NotificationPublisher notificationPublisher;
	private final MediaService mediaService;
	private final MeterRegistry metrics;

	public PostModerationConsumer(PostRepository postRepository, NsfwChecker nsfwChecker,
			NotificationPublisher notificationPublisher, MediaService mediaService, MeterRegistry metrics) {
		this.metrics = metrics;
		this.postRepository = postRepository;
		this.nsfwChecker = nsfwChecker;
		this.notificationPublisher = notificationPublisher;
		this.mediaService = mediaService;
	}

	@KafkaListener(topics = Topics.POST_UPLOADED)
	public void onPostUploaded(PostUploadedEvent event) {
		Post post = postRepository.findById(event.postId())
				.orElseThrow(() -> new IllegalStateException("post not found: " + event.postId()));

		// Delivery is at least once, so this event may come twice (or after an admin has already decided):
		// only a post still waiting for its first verdict is moderated.
		if (post.getStatus() != PostStatus.PENDING) {
			return;
		}

		NsfwVerdict verdict = nsfwChecker.check(mediaService.download(post.getMediaKey()));

		post.setStatus(switch (verdict) {
			case SAFE -> PostStatus.PUBLISHED;
			case FLAGGED -> PostStatus.FLAGGED;
			case REJECTED -> PostStatus.REJECTED;
		});

		postRepository.save(post);
		metrics.counter("instaklon.moderation.verdicts", "verdict", verdict.name()).increment();

		// User story 7: only a hard rejection notifies the author — PUBLISHED
		// is the expected/silent outcome, and FLAGGED awaits admin review first.
		if (verdict == NsfwVerdict.REJECTED) {
			notificationPublisher.publish(
					new NotificationEvent(NotificationType.POST_REJECTED, post.getUserId(), null, post.getId()));
		}
	}

}
