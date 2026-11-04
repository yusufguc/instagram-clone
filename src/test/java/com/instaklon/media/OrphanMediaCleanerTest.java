package com.instaklon.media;

import com.instaklon.post.PostRepository;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Deleting is the dangerous direction: a file wrongly judged unreferenced is a user's photo gone. Each rule that keeps
 * a file is checked on its own, against a store and a database that are mocks, so nothing real can be touched.
 */
class OrphanMediaCleanerTest {

	private static final Instant NOW = Instant.parse("2026-11-04T12:00:00Z");
	private static final Instant CUTOFF = NOW.minus(Duration.ofHours(24));
	private static final Instant OLD = NOW.minus(Duration.ofDays(3));
	private static final Instant RECENT = NOW.minus(Duration.ofMinutes(5));

	private final MediaService media = mock(MediaService.class);
	private final PostRepository posts = mock(PostRepository.class);

	private OrphanMediaCleaner cleaner(boolean dryRun) {
		return new OrphanMediaCleaner(media, posts, Duration.ofHours(1), Duration.ofHours(1), Duration.ofHours(24), 0.5, dryRun,
				Duration.ofSeconds(1));
	}

	private static MediaService.StoredObject file(String key, Instant at) {
		return new MediaService.StoredObject(key, at);
	}

	@Test
	void anOldFileNoPostPointsToIsDeleted() {
		when(media.list()).thenReturn(List.of(file("posts/a.png", OLD)));

		int deleted = cleaner(false).clean(CUTOFF);

		assertThat(deleted).isEqualTo(1);
		verify(media).delete("posts/a.png");
	}

	@Test
	void aFileWithinTheGracePeriodIsKeptEvenIfNoPostPointsToItYet() {
		when(media.list()).thenReturn(List.of(file("posts/new.png", RECENT)));

		assertThat(cleaner(false).clean(CUTOFF)).isZero();

		verify(media, never()).delete(anyString());
	}

	@Test
	void anOldFileAPostPointsToIsKeptAndSoIsAThumbnailOne() {
		when(media.list()).thenReturn(List.of(file("posts/used.png", OLD), file("posts/thumbnails/used.jpg", OLD),
				file("posts/orphan.png", OLD)));
		when(posts.findMediaKeysIn(any())).thenReturn(List.of("posts/used.png"));
		when(posts.findThumbnailKeysIn(any())).thenReturn(List.of("posts/thumbnails/used.jpg"));

		assertThat(cleaner(false).clean(CUTOFF)).isEqualTo(1);

		verify(media).delete("posts/orphan.png");
		verify(media, never()).delete("posts/used.png");
		verify(media, never()).delete("posts/thumbnails/used.jpg");
	}

	@Test
	void itRefusesToDeleteWhenMostOfWhatIsStoredLooksUnreferenced() {
		// 80 old files and none of them known to the database: far more likely the wrong database than 80 orphans
		List<MediaService.StoredObject> stored = new ArrayList<>();
		for (int i = 0; i < 80; i++) {
			stored.add(file("posts/" + i + ".png", OLD));
		}
		when(media.list()).thenReturn(stored);

		assertThat(cleaner(false).clean(CUTOFF)).isZero();

		verify(media, never()).delete(anyString());
	}

	@Test
	void aLargeShareIsFineWhenItIsStillAMinorityOfAllTheFiles() {
		List<MediaService.StoredObject> stored = new ArrayList<>();
		List<String> used = new ArrayList<>();
		for (int i = 0; i < 100; i++) {
			stored.add(file("posts/used" + i + ".png", OLD));
			used.add("posts/used" + i + ".png");
		}
		for (int i = 0; i < 60; i++) {
			stored.add(file("posts/orphan" + i + ".png", OLD)); // 60 of 160: under the half
		}
		when(media.list()).thenReturn(stored);
		when(posts.findMediaKeysIn(any())).thenAnswer(call -> {
			List<String> asked = new ArrayList<>(call.<java.util.Collection<String>>getArgument(0));
			asked.retainAll(used);
			return asked;
		});

		assertThat(cleaner(false).clean(CUTOFF)).isEqualTo(60);
	}

	@Test
	void aDryRunOnlyReports() {
		when(media.list()).thenReturn(List.of(file("posts/a.png", OLD)));

		assertThat(cleaner(true).clean(CUTOFF)).isZero();

		verify(media, never()).delete(anyString());
	}

	@Test
	void oneFileThatCannotBeDeletedDoesNotStopTheOthers() {
		when(media.list()).thenReturn(List.of(file("posts/a.png", OLD), file("posts/b.png", OLD)));
		doThrow(new IllegalStateException("storage hiccup")).when(media).delete("posts/a.png");

		assertThat(cleaner(false).clean(CUTOFF)).isEqualTo(1);

		verify(media).delete("posts/b.png");
	}

	@Test
	void afterAFailedSaveTheUploadIsDeletedWhenNoPostPointsToIt() {
		when(posts.existsByMediaKey("posts/x.png")).thenReturn(false);

		cleaner(false).discardIfUnreferenced(new UploadedMedia("posts/x.png", "posts/thumbnails/x.jpg"));

		verify(media).delete("posts/x.png");
		verify(media).delete("posts/thumbnails/x.jpg");
	}

	@Test
	void afterAFailedSaveAPostThatDoesPointToTheUploadKeepsIt() {
		// the commit's answer may have been lost while the commit itself went through
		when(posts.existsByMediaKey("posts/x.png")).thenReturn(true);

		cleaner(false).discardIfUnreferenced(new UploadedMedia("posts/x.png", "posts/thumbnails/x.jpg"));

		verify(media, never()).delete(anyString());
	}

	@Test
	void afterAFailedSaveAnUnreachableDatabaseLeavesTheUploadForThePeriodicPass() {
		when(posts.existsByMediaKey(anyString())).thenThrow(new IllegalStateException("database down"));

		cleaner(false).discardIfUnreferenced(new UploadedMedia("posts/x.png", "posts/thumbnails/x.jpg"));

		verify(media, never()).delete(anyString());
		verify(media, times(0)).list();
	}

}
