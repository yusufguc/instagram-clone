package com.instaklon.post;

import com.instaklon.follow.Follow;
import com.instaklon.follow.FollowRepository;
import com.instaklon.follow.FollowStatus;
import com.instaklon.user.User;
import com.instaklon.user.UserRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Who may see a post is decided for one post (canView) and for a list (visibleTo). They must never disagree:
 * every combination of who is looking, the post's status, the author's account and the follow is checked
 * against the rule as it is written down, through both.
 */
class PostAccessPolicyTest {

	enum Author { PUBLIC, PRIVATE, UNKNOWN }

	enum Follows { NONE, PENDING, ACCEPTED }

	private static final long VIEWER = 1L;
	private static final long OTHER_AUTHOR = 2L;

	static Stream<org.junit.jupiter.params.provider.Arguments> everyCombination() {
		Stream.Builder<org.junit.jupiter.params.provider.Arguments> cases = Stream.builder();
		for (boolean viewerIsAuthor : new boolean[] { true, false }) {
			for (PostStatus status : PostStatus.values()) {
				for (Author author : Author.values()) {
					for (Follows follows : Follows.values()) {
						cases.add(org.junit.jupiter.params.provider.Arguments.of(viewerIsAuthor, status, author, follows));
					}
				}
			}
		}
		return cases.build();
	}

	// The rule, stated independently of the implementation. An author nobody can find counts as private.
	private static boolean expected(boolean viewerIsAuthor, PostStatus status, Author author, Follows follows) {
		if (viewerIsAuthor) {
			return true;
		}
		boolean authorIsPrivate = author != Author.PUBLIC;
		return status == PostStatus.PUBLISHED && (!authorIsPrivate || follows == Follows.ACCEPTED);
	}

	@ParameterizedTest(name = "viewerIsAuthor={0} status={1} author={2} follows={3}")
	@MethodSource("everyCombination")
	void oneRuleForOnePostAndForAList(boolean viewerIsAuthor, PostStatus status, Author author, Follows follows) {
		long authorId = viewerIsAuthor ? VIEWER : OTHER_AUTHOR;
		UserRepository users = mock(UserRepository.class);
		FollowRepository followRepository = mock(FollowRepository.class);

		if (author != Author.UNKNOWN || viewerIsAuthor) {
			User user = User.builder().id(authorId).privateAccount(author == Author.PRIVATE).build();
			when(users.findById(authorId)).thenReturn(Optional.of(user));
			when(users.findAllById(any())).thenReturn(List.of(user));
		}
		else {
			when(users.findById(authorId)).thenReturn(Optional.empty());
			when(users.findAllById(any())).thenReturn(List.of());
		}
		if (follows != Follows.NONE) {
			FollowStatus followStatus = follows == Follows.ACCEPTED ? FollowStatus.ACCEPTED : FollowStatus.PENDING;
			Follow follow = Follow.builder().followerId(VIEWER).followeeId(authorId).status(followStatus).build();
			when(followRepository.findByFollowerIdAndFolloweeId(VIEWER, authorId)).thenReturn(Optional.of(follow));
			when(followRepository.findByFollowerIdAndStatus(eq(VIEWER), eq(FollowStatus.ACCEPTED)))
					.thenReturn(follows == Follows.ACCEPTED ? List.of(follow) : List.of());
		}
		else {
			when(followRepository.findByFollowerIdAndFolloweeId(VIEWER, authorId)).thenReturn(Optional.empty());
			when(followRepository.findByFollowerIdAndStatus(eq(VIEWER), eq(FollowStatus.ACCEPTED))).thenReturn(List.of());
		}
		PostAccessPolicy policy = new PostAccessPolicy(users, followRepository);
		Post post = Post.builder().id(10L).userId(authorId).status(status).build();

		boolean expected = expected(viewerIsAuthor, status, author, follows);

		assertThat(policy.canView(post, VIEWER)).as("canView").isEqualTo(expected);
		assertThat(policy.visibleTo(VIEWER, List.of(post)).contains(post)).as("visibleTo").isEqualTo(expected);
	}

}
