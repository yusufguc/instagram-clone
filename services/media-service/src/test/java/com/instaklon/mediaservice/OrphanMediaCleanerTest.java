package com.instaklon.mediaservice;

import com.instaklon.contracts.media.CheckOwnerReply;
import com.instaklon.contracts.media.CheckOwnerRequest;
import com.instaklon.contracts.media.MediaGrpc;
import com.instaklon.mediaservice.cleanup.MediaCleanupRepository;
import com.instaklon.mediaservice.cleanup.OrphanMediaCleaner;
import com.instaklon.mediaservice.storage.MediaStorage;
import com.instaklon.mediaservice.storage.MediaStorage.Listed;
import com.instaklon.mediaservice.storage.ObjectMissingException;
import com.instaklon.mediaservice.storage.StorageUnavailableException;
import io.grpc.ManagedChannel;
import io.grpc.netty.NettyChannelBuilder;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

/**
 * ADR-0014 step 6: the orphan cleanup against a real Postgres and a real S3 server. The listing is stubbed (Garage always
 * says an object was written just now, and the age is what the cleanup decides on); deleting is real, so a test sees
 * whether an object is gone. The database is shared with the other tests, so every test looks only at its own keys.
 */
class OrphanMediaCleanerTest extends ServiceTestBase {

	private static final Duration GRACE = Duration.ofHours(24);
	private static final Duration OLD = Duration.ofDays(3);
	private static final Duration YOUNG = Duration.ofHours(1);

	private static ManagedChannel channel;
	private static MediaGrpc.MediaBlockingStub media;

	@Autowired
	MediaStorage realStorage;

	@Autowired
	org.springframework.jdbc.core.simple.JdbcClient jdbcClient;

	// Not the bean: that one is a proxy, and a proxy cannot be spied.
	MediaCleanupRepository realRepository;

	@Autowired
	JdbcTemplate jdbc;

	@BeforeEach
	void isolate() {
		realRepository = new MediaCleanupRepository(jdbcClient);
		// other tests leave old unposted rows behind; the counters here must count only this test's
		jdbc.update("DELETE FROM media_objects WHERE post_id IS NULL AND created_at < now() - interval '1 day'");
	}

	@BeforeAll
	static void connect() {
		channel = NettyChannelBuilder.forAddress("localhost", GRPC_PORT).usePlaintext().build();
		media = MediaGrpc.newBlockingStub(channel);
	}

	@AfterAll
	static void disconnect() {
		channel.shutdownNow();
	}

	/** A photo and its thumbnail, both stored; the row is written by the test. */
	private record Photo(String key, String thumbnail) {
		static Photo stored() {
			Photo photo = new Photo("posts/cl-" + UUID.randomUUID() + ".png", "posts/thumbnails/cl-" + UUID.randomUUID() + ".jpg");
			putObject(photo.key, new byte[] { 1, 2, 3 }, "image/png");
			putObject(photo.thumbnail, new byte[] { 4 }, "image/jpeg");
			return photo;
		}
	}

	private static Listed listed(String key, Duration age) {
		return new Listed(key, Instant.now().minus(age));
	}

	private void row(Photo photo, Long postId, Duration createdAgo, Duration claimedAgo) {
		jdbc.update("INSERT INTO media_objects (media_key, thumbnail_key, owner_user_id, post_id, created_at, claimed_at)"
				+ " VALUES (?, ?, ?, ?, ?, ?)", photo.key, photo.thumbnail, 41L, postId,
				Timestamp.from(Instant.now().minus(createdAgo)), claimedAgo == null ? null : Timestamp.from(Instant.now().minus(claimedAgo)));
	}

	private boolean rowExists(Photo photo) {
		return jdbc.queryForObject("SELECT count(*) FROM media_objects WHERE media_key = ?", Long.class, photo.key) == 1L;
	}

	private boolean objectExists(String key) {
		try {
			realStorage.download(key);
			return true;
		}
		catch (ObjectMissingException e) {
			return false;
		}
	}

	private OrphanMediaCleaner cleaner(MediaStorage storage, MediaCleanupRepository repository, MeterRegistry metrics, boolean dryRun,
			List<Listed> listing) {
		doReturn(listing).when(storage).list();
		return new OrphanMediaCleaner(storage, repository, metrics, Duration.ofHours(1), Duration.ofHours(1), GRACE, 0.5,
				dryRun, Duration.ofSeconds(1));
	}

	private OrphanMediaCleaner cleaner(MeterRegistry metrics, boolean dryRun, List<Listed> listing) {
		return cleaner(spy(realStorage), realRepository, metrics, dryRun, listing);
	}

	private static List<Listed> both(Photo photo, Duration age) {
		return List.of(listed(photo.key, age), listed(photo.thumbnail, age));
	}

	private static Instant cutoff() {
		return Instant.now().minus(GRACE);
	}

	private double deleted(MeterRegistry metrics, String kind) {
		return metrics.counter("instaklon.media.cleanup.deleted", "kind", kind).count();
	}

	@Test
	void anOldUnpostedUnclaimedPhotoLosesBothObjectsAndItsRow() {
		Photo photo = Photo.stored();
		row(photo, null, OLD, null);
		MeterRegistry metrics = new SimpleMeterRegistry();

		cleaner(metrics, false, both(photo, OLD)).clean(cutoff());

		assertThat(objectExists(photo.key)).isFalse();
		assertThat(objectExists(photo.thumbnail)).isFalse();
		assertThat(rowExists(photo)).isFalse();
		assertThat(deleted(metrics, "file")).isEqualTo(2);
		assertThat(deleted(metrics, "row")).isEqualTo(1);
	}

	@Test
	void aPostedPhotoIsKeptHoweverOldAndUnclaimed() {
		Photo photo = Photo.stored();
		row(photo, 900_001L, OLD, null);

		cleaner(new SimpleMeterRegistry(), false, both(photo, OLD)).clean(cutoff());

		assertThat(objectExists(photo.key)).isTrue();
		assertThat(objectExists(photo.thumbnail)).isTrue();
		assertThat(rowExists(photo)).isTrue();
	}

	@Test
	void anUnpostedPhotoYoungerThanTheGraceIsKept() {
		Photo photo = Photo.stored();
		row(photo, null, YOUNG, null);

		cleaner(new SimpleMeterRegistry(), false, both(photo, YOUNG)).clean(cutoff());

		assertThat(objectExists(photo.key)).isTrue();
		assertThat(objectExists(photo.thumbnail)).isTrue();
		assertThat(rowExists(photo)).isTrue();
	}

	@Test
	void anOldPhotoClaimedWithinTheGraceIsKeptEvenThoughItsPostHasNotArrivedYet() {
		Photo photo = Photo.stored();
		row(photo, null, OLD, YOUNG);

		// the objects are old too: only the claim keeps them
		cleaner(new SimpleMeterRegistry(), false, both(photo, OLD)).clean(cutoff());

		assertThat(objectExists(photo.key)).isTrue();
		assertThat(objectExists(photo.thumbnail)).isTrue();
		assertThat(rowExists(photo)).isTrue();
	}

	@Test
	void anOldPhotoClaimedLongAgoIsKeptBecauseItsPostIdMayJustBeLate() {
		Photo photo = Photo.stored();
		row(photo, null, OLD, Duration.ofDays(2));

		cleaner(new SimpleMeterRegistry(), false, both(photo, OLD)).clean(cutoff());

		assertThat(objectExists(photo.key)).isTrue();
		assertThat(objectExists(photo.thumbnail)).isTrue();
		assertThat(rowExists(photo)).isTrue();
	}

	@Test
	void anOldObjectWithNoRowIsDeletedAndAYoungOneIsKept() {
		Photo old = Photo.stored();
		Photo young = Photo.stored();
		MeterRegistry metrics = new SimpleMeterRegistry();
		List<Listed> listing = new ArrayList<>(both(old, OLD));
		listing.addAll(both(young, YOUNG));

		cleaner(metrics, false, listing).clean(cutoff());

		assertThat(objectExists(old.key)).isFalse();
		assertThat(objectExists(old.thumbnail)).isFalse();
		assertThat(objectExists(young.key)).isTrue();
		assertThat(objectExists(young.thumbnail)).isTrue();
		assertThat(deleted(metrics, "file")).isEqualTo(2);
	}

	@Test
	void aPassThatWouldDeleteMostOfTheStoreIsRefusedAndDeletesNothing() {
		Photo photo = Photo.stored();
		row(photo, null, OLD, null);
		MeterRegistry metrics = new SimpleMeterRegistry();
		List<Listed> listing = new ArrayList<>(both(photo, OLD));
		for (int i = 0; i < 60; i++) {
			listing.add(listed("posts/cl-nothing-" + UUID.randomUUID(), OLD));
		}
		MediaStorage storage = spy(realStorage);

		cleaner(storage, realRepository, metrics, false, listing).clean(cutoff());

		assertThat(metrics.counter("instaklon.media.cleanup.refused").count()).isEqualTo(1);
		assertThat(deleted(metrics, "file")).isZero();
		assertThat(objectExists(photo.key)).isTrue();
		assertThat(objectExists(photo.thumbnail)).isTrue();
		assertThat(rowExists(photo)).isTrue();
		org.mockito.Mockito.verify(storage, org.mockito.Mockito.never()).delete(any());
	}

	@Test
	void aDryRunDeletesNothing() {
		Photo photo = Photo.stored();
		row(photo, null, OLD, null);
		MeterRegistry metrics = new SimpleMeterRegistry();

		cleaner(metrics, true, both(photo, OLD)).clean(cutoff());

		assertThat(objectExists(photo.key)).isTrue();
		assertThat(objectExists(photo.thumbnail)).isTrue();
		assertThat(rowExists(photo)).isTrue();
		assertThat(deleted(metrics, "file")).isZero();
		assertThat(deleted(metrics, "row")).isZero();
	}

	@Test
	void whenAnObjectCannotBeDeletedTheRowStaysGoneAndTheNextPassRemovesTheLeftover() {
		Photo photo = Photo.stored();
		row(photo, null, OLD, null);
		MediaStorage storage = spy(realStorage);
		doThrow(new StorageUnavailableException("boom", null)).when(storage).delete(photo.thumbnail);
		MeterRegistry metrics = new SimpleMeterRegistry();

		cleaner(storage, realRepository, metrics, false, both(photo, OLD)).clean(cutoff());

		// the row does not come back; the thumbnail is a file without a row now, and nobody can claim it
		assertThat(rowExists(photo)).isFalse();
		assertThat(objectExists(photo.key)).isFalse();
		assertThat(objectExists(photo.thumbnail)).isTrue();
		assertThat(metrics.counter("instaklon.media.cleanup.failed", "kind", "file").count()).isEqualTo(1);
		assertThat(owned(photo.key, 41L)).isEqualTo(owned("posts/never-existed-" + UUID.randomUUID(), 41L));

		// storage is back: the next pass sees the thumbnail as an old file without a row
		cleaner(spy(realStorage), realRepository, new SimpleMeterRegistry(), false, List.of(listed(photo.thumbnail, OLD))).clean(cutoff());

		assertThat(objectExists(photo.thumbnail)).isFalse();
	}

	@Test
	void aRowThatIsPostedBetweenTheScanAndTheDeleteSurvivesWithItsObjects() {
		survivesAChangeAfterTheScan("UPDATE media_objects SET post_id = 900002 WHERE media_key = ?");
	}

	@Test
	void aRowThatIsClaimedBetweenTheScanAndTheDeleteSurvivesWithItsObjects() {
		survivesAChangeAfterTheScan("UPDATE media_objects SET claimed_at = now() WHERE media_key = ?");
	}

	private void survivesAChangeAfterTheScan(String update) {
		Photo photo = Photo.stored();
		row(photo, null, OLD, null);
		MediaCleanupRepository repository = spy(realRepository);
		doAnswer(call -> {
			Object orphans = call.callRealMethod();
			// the photo is posted or claimed right after the scan found it unposted and unclaimed
			jdbc.update(update, photo.key);
			return orphans;
		}).when(repository).orphanRows(any());

		// both objects are old and were unreferenced at scan time, so the file pass sees them as candidates too
		cleaner(spy(realStorage), repository, new SimpleMeterRegistry(), false, both(photo, OLD)).clean(cutoff());

		assertThat(rowExists(photo)).isTrue();
		assertThat(objectExists(photo.key)).isTrue();
		assertThat(objectExists(photo.thumbnail)).isTrue();
	}

	@Test
	void anOldFileThatGainsARowAfterTheScanSurvives() {
		Photo photo = Photo.stored();
		MediaCleanupRepository repository = spy(realRepository);
		doAnswer(call -> {
			Object orphans = call.callRealMethod();
			// an upsert (media-imports, post-uploaded) creates a row for the old key after the scan found no row
			row(photo, null, YOUNG, null);
			return orphans;
		}).when(repository).orphanRows(any());

		cleaner(spy(realStorage), repository, new SimpleMeterRegistry(), false, both(photo, OLD)).clean(cutoff());

		assertThat(rowExists(photo)).isTrue();
		assertThat(objectExists(photo.key)).isTrue();
		assertThat(objectExists(photo.thumbnail)).isTrue();
	}

	@Test
	void afterTheCleanupCheckOwnerAnswersAsForAMissingKey() {
		Photo photo = Photo.stored();
		row(photo, null, OLD, null);
		assertThat(owned(photo.key, 41L).getOwned()).isTrue();
		// the claim above is fresh; take it back so the photo is an orphan again
		jdbc.update("UPDATE media_objects SET claimed_at = NULL WHERE media_key = ?", photo.key);

		cleaner(new SimpleMeterRegistry(), false, both(photo, OLD)).clean(cutoff());

		CheckOwnerReply reply = owned(photo.key, 41L);
		assertThat(reply.getOwned()).isFalse();
		assertThat(reply.getThumbnailKey()).isEmpty();
		assertThat(reply).isEqualTo(owned("posts/never-existed-" + UUID.randomUUID(), 41L));
	}

	@Test
	void checkOwnerClaimsForTheOwnerOnly() {
		Photo photo = Photo.stored();
		row(photo, null, OLD, null);

		CheckOwnerReply someoneElse = owned(photo.key, 42L);
		CheckOwnerReply missing = owned("posts/none-" + UUID.randomUUID(), 41L);
		assertThat(someoneElse.getOwned()).isFalse();
		assertThat(someoneElse).isEqualTo(missing);
		assertThat(claimedAt(photo)).isNull();

		CheckOwnerReply owner = owned(photo.key, 41L);
		assertThat(owner.getOwned()).isTrue();
		assertThat(owner.getThumbnailKey()).isEqualTo(photo.thumbnail);
		assertThat(claimedAt(photo)).isNotNull().isAfter(Timestamp.from(Instant.now().minus(Duration.ofMinutes(1))));
	}

	private Timestamp claimedAt(Photo photo) {
		return jdbc.queryForObject("SELECT claimed_at FROM media_objects WHERE media_key = ?", Timestamp.class, photo.key);
	}

	private CheckOwnerReply owned(String key, long user) {
		return media.checkOwner(CheckOwnerRequest.newBuilder().setMediaKey(key).setUserId(user).build());
	}

}
