package com.instaklon.post;

import com.instaklon.common.BadRequestException;
import com.instaklon.common.ConflictException;
import com.instaklon.common.NotFoundException;
import com.instaklon.media.MediaServiceClient;
import com.instaklon.media.MediaService;
import com.instaklon.media.OrphanMediaCleaner;
import com.instaklon.media.UploadedMedia;
import com.instaklon.post.dto.PostResponse;
import com.instaklon.events.Topics;
import com.instaklon.events.post.PostUploadedEvent;
import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import com.instaklon.outbox.OutboxPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class PostService {

	private static final int MAX_CAPTION_LENGTH = 2200;

	private final PostRepository postRepository;
	private final OutboxPublisher outbox;
	private final TransactionTemplate transaction;
	private final MediaService mediaService;
	private final UserRepository userRepository;
	private final PostEngagementStats engagementStats;
	private final PostAccessPolicy accessPolicy;
	private final OrphanMediaCleaner orphanMedia;
	private final MediaServiceClient mediaClient;

	public PostService(PostRepository postRepository, OutboxPublisher outbox, PlatformTransactionManager transactionManager,
			MediaService mediaService, UserRepository userRepository, PostEngagementStats engagementStats,
			PostAccessPolicy accessPolicy, OrphanMediaCleaner orphanMedia, MediaServiceClient mediaClient) {
		this.orphanMedia = orphanMedia;
		this.mediaClient = mediaClient;
		this.postRepository = postRepository;
		this.outbox = outbox;
		this.transaction = new TransactionTemplate(transactionManager);
		this.mediaService = mediaService;
		this.userRepository = userRepository;
		this.engagementStats = engagementStats;
		this.accessPolicy = accessPolicy;
	}

	/**
	 * Step 5 of ADR-0014: the photo is already in storage, uploaded to media-service by this user. Asks media-service whether
	 * the caller owns the key, with one answer for "not yours" and "no such key" (a 400, so the response does not say which
	 * keys exist). An outage of media-service is a {@link MediaUnavailableException} (503): a post is never accepted on a key
	 * nobody could check.
	 *
	 * A failed save does not delete anything: the upload stays valid and the user may try again; an upload that is never
	 * posted is cleaned up later (ADR-0014).
	 */
	public PostResponse createPostFromKey(Long userId, String mediaKey, String caption) {
		validateCaption(caption);
		if (mediaKey == null || mediaKey.isBlank()) {
			throw new BadRequestException("mediaKey must not be blank");
		}
		MediaServiceClient.OwnedMedia owned = mediaClient.checkOwner(mediaKey, userId)
				.orElseThrow(() -> new BadRequestException("mediaKey is not valid"));

		Post saved;
		try {
			saved = save(userId, caption, mediaKey, owned.thumbnailKey());
		}
		catch (DataIntegrityViolationException e) {
			// V24: one photo, one post. Only the owner gets here (the check above), so this does not leak anything.
			if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("idx_posts_media_key_unique")) {
				throw new ConflictException("this photo already has a post");
			}
			throw e;
		}
		return toResponse(saved, userId);
	}

	/** @deprecated the photo goes to {@code POST /api/media}; removed in ADR-0014 step 6 */
	@Deprecated
	public PostResponse createPost(Long userId, String caption, MultipartFile image) {
		validateCaption(caption);
		UploadedMedia media = mediaService.upload(image);

		Post saved;
		try {
			saved = save(userId, caption, media.mediaKey(), media.thumbnailKey());
		}
		catch (RuntimeException e) {
			// The files are already in storage, which cannot be rolled back with the transaction.
			orphanMedia.discardIfUnreferenced(media);
			throw e;
		}

		return toResponse(saved, userId);
	}

	/**
	 * The post and the "post uploaded" event are saved together or not at all, and Kafka is never waited on: the outbox relay
	 * sends the event once Kafka is reachable, so an outage cannot orphan a PENDING post or fail the request after the post
	 * already exists.
	 */
	private Post save(Long userId, String caption, String mediaKey, String thumbnailKey) {
		return transaction.execute(status -> {
			Post created = postRepository.save(Post.builder()
					.userId(userId)
					.caption(caption)
					.status(PostStatus.PENDING)
					.mediaKey(mediaKey)
					.thumbnailKey(thumbnailKey)
					.build());
			// The username and caption travel with the question so the admin queue (moderation-service) can show the
			// post without asking back (ADR-0012).
			String username = userRepository.findById(userId).map(User::getUsername).orElse(null);
			outbox.publish(Topics.POST_UPLOADED, created.getId().toString(), new PostUploadedEvent(created.getId(),
					created.getUserId(), created.getMediaKey(), username, created.getCaption(),
					created.getCreatedAt().toEpochMilli(), created.getThumbnailKey()));
			return created;
		});
	}

	public PostResponse getPost(Long id, Long viewerId) {
		// Not visible to this viewer looks exactly like not existing, so a private post's id reveals nothing.
		Post post = postRepository.findById(id)
				.filter(found -> accessPolicy.canView(found, viewerId))
				.orElseThrow(() -> new NotFoundException("post not found: " + id));
		return toResponse(post, viewerId);
	}

	private void validateCaption(String caption) {
		if (caption == null || caption.isBlank()) {
			throw new BadRequestException("caption must not be blank");
		}
		if (caption.length() > MAX_CAPTION_LENGTH) {
			throw new BadRequestException("caption must be at most " + MAX_CAPTION_LENGTH + " characters");
		}
	}

	public PostResponse toResponse(Post post, Long viewerId) {
		return toResponses(List.of(post), viewerId).get(0);
	}

	/**
	 * Builds the cards for a list of posts with a fixed number of queries
	 * (authors, like counts, the viewer's likes, comment counts) however long the
	 * list is, instead of asking per post.
	 */
	public List<PostResponse> toResponses(List<Post> posts, Long viewerId) {
		if (posts.isEmpty()) {
			return List.of();
		}
		List<Long> postIds = posts.stream().map(Post::getId).toList();
		List<Long> authorIds = posts.stream().map(Post::getUserId).distinct().toList();

		Map<Long, String> usernames = userRepository.findAllById(authorIds).stream()
				.collect(Collectors.toMap(User::getId, User::getUsername));
		Map<Long, Long> likeCounts = engagementStats.likeCounts(postIds);
		Set<Long> likedByViewer = engagementStats.likedByViewer(viewerId, postIds);
		Map<Long, Long> commentCounts = engagementStats.commentCounts(postIds);

		// One call for the whole page. An address that did not come back (media-service is out of reach) is null, and the
		// card is built without that image.
		Map<String, String> imageUrls = mediaClient.signedUrls(posts.stream()
				.flatMap(post -> Stream.of(post.getMediaKey(), post.getThumbnailKey())).filter(Objects::nonNull).toList());

		return posts.stream()
				.map(post -> new PostResponse(post.getId(), post.getUserId(), usernames.get(post.getUserId()),
						post.getCaption(), post.getStatus(), likeCounts.getOrDefault(post.getId(), 0L),
						likedByViewer.contains(post.getId()), commentCounts.getOrDefault(post.getId(), 0L),
						urlOf(imageUrls, post.getMediaKey()), urlOf(imageUrls, post.getThumbnailKey()), post.getCreatedAt()))
				.toList();
	}

	// Map.get(null) throws on the maps this works with, and a post without a thumbnail has a null key.
	private static String urlOf(Map<String, String> imageUrls, String key) {
		return key != null ? imageUrls.get(key) : null;
	}

}
