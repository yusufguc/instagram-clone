package com.instaklon;

import com.instaklon.support.TestAccounts.Account;
import com.instaklon.follow.FollowStatus;
import com.instaklon.follow.dto.FollowRequestResponse;
import com.instaklon.follow.dto.FollowResponse;
import com.instaklon.follow.dto.PendingCountResponse;
import com.instaklon.user.dto.UpdatePrivacyRequest;
import com.instaklon.user.dto.UserResponse;
import com.instaklon.user.dto.UserSummaryResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers user stories 3-5: following a public account is immediate,
 * following a private account requires an approval step, and only the
 * target account owner may approve/reject their own incoming requests.
 */
class FollowIntegrationTest extends IntegrationTestBase {

	@Autowired
	TestRestTemplate restTemplate;

	private Account register(String username, String email) {
		return accounts.register(username, email);
	}

	private HttpHeaders authHeaders(String accessToken) {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth(accessToken);
		return headers;
	}

	@Test
	void followingAPublicAccountIsImmediatelyAccepted() {
		Account follower = register("pub_follower", "pub_follower@example.com");
		Account followee = register("pub_followee", "pub_followee@example.com");

		ResponseEntity<FollowResponse> response = restTemplate.exchange(
				"/api/users/" + followee.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(follower.accessToken())), FollowResponse.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(response.getBody().status()).isEqualTo(FollowStatus.ACCEPTED);
	}

	@Test
	void followingAPrivateAccountRequiresApproval() {
		Account follower = register("priv_follower", "priv_follower@example.com");
		Account followee = register("priv_followee", "priv_followee@example.com");

		ResponseEntity<UserResponse> privacyResponse = restTemplate.exchange("/api/users/me/privacy", HttpMethod.PATCH,
				new HttpEntity<>(new UpdatePrivacyRequest(true), authHeaders(followee.accessToken())),
				UserResponse.class);
		assertThat(privacyResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(privacyResponse.getBody().privateAccount()).isTrue();

		ResponseEntity<FollowResponse> followResponse = restTemplate.exchange(
				"/api/users/" + followee.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(follower.accessToken())), FollowResponse.class);
		assertThat(followResponse.getBody().status()).isEqualTo(FollowStatus.PENDING);
		Long requestId = followResponse.getBody().id();

		// the follower themself may not approve their own request
		ResponseEntity<String> forbidden = restTemplate.exchange(
				"/api/follow-requests/" + requestId + "/approve", HttpMethod.POST,
				new HttpEntity<>(authHeaders(follower.accessToken())), String.class);
		assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

		ResponseEntity<FollowRequestResponse[]> pending = restTemplate.exchange(
				"/api/follow-requests", HttpMethod.GET,
				new HttpEntity<>(authHeaders(followee.accessToken())), FollowRequestResponse[].class);
		assertThat(pending.getBody()).hasSize(1);
		assertThat(pending.getBody()[0].followerUsername()).isEqualTo("priv_follower");

		ResponseEntity<FollowResponse> approveResponse = restTemplate.exchange(
				"/api/follow-requests/" + requestId + "/approve", HttpMethod.POST,
				new HttpEntity<>(authHeaders(followee.accessToken())), FollowResponse.class);
		assertThat(approveResponse.getBody().status()).isEqualTo(FollowStatus.ACCEPTED);
	}

	@Test
	void followersAndFollowingListsAreVisibleToAnyoneForAPublicAccount() {
		Account userA = register("list_user_a", "list_user_a@example.com");
		Account userB = register("list_user_b", "list_user_b@example.com");
		Account stranger = register("list_stranger", "list_stranger@example.com");

		restTemplate.exchange("/api/users/" + userA.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(userB.accessToken())), FollowResponse.class);

		ResponseEntity<UserSummaryResponse[]> followers = restTemplate.exchange(
				"/api/users/" + userA.userId() + "/followers", HttpMethod.GET,
				new HttpEntity<>(authHeaders(stranger.accessToken())), UserSummaryResponse[].class);
		assertThat(followers.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(followers.getBody()).extracting(UserSummaryResponse::username).containsExactly("list_user_b");

		ResponseEntity<UserSummaryResponse[]> following = restTemplate.exchange(
				"/api/users/" + userB.userId() + "/following", HttpMethod.GET,
				new HttpEntity<>(authHeaders(stranger.accessToken())), UserSummaryResponse[].class);
		assertThat(following.getBody()).extracting(UserSummaryResponse::username).containsExactly("list_user_a");

		ResponseEntity<UserSummaryResponse[]> searchResults = restTemplate.exchange(
				"/api/users/search?q=list_user_a", HttpMethod.GET,
				new HttpEntity<>(authHeaders(stranger.accessToken())), UserSummaryResponse[].class);
		assertThat(searchResults.getBody()).extracting(UserSummaryResponse::username).contains("list_user_a");
	}

	@Test
	void aPrivateAccountsFollowListsAreOpenToItsOwnerAndApprovedFollowersOnly() {
		Account owner = register("private_owner", "private_owner@example.com");
		Account stranger = register("private_stranger", "private_stranger@example.com");
		Account insider = register("private_insider", "private_insider@example.com");
		Account applicant = register("private_applicant", "private_applicant@example.com");

		restTemplate.exchange("/api/users/me/privacy", HttpMethod.PATCH,
				new HttpEntity<>(new UpdatePrivacyRequest(true), authHeaders(owner.accessToken())),
				UserResponse.class);
		FollowResponse accepted = restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(insider.accessToken())), FollowResponse.class).getBody();
		restTemplate.exchange("/api/follow-requests/" + accepted.id() + "/approve", HttpMethod.POST,
				new HttpEntity<>(authHeaders(owner.accessToken())), String.class);
		restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(applicant.accessToken())), FollowResponse.class); // stays pending

		for (String list : new String[] { "followers", "following" }) {
			String url = "/api/users/" + owner.userId() + "/" + list;
			assertThat(listStatus(url, stranger)).as(list + " for a stranger").isEqualTo(HttpStatus.FORBIDDEN);
			assertThat(listStatus(url, applicant)).as(list + " for a pending applicant").isEqualTo(HttpStatus.FORBIDDEN);
			assertThat(listStatus(url, insider)).as(list + " for an approved follower").isEqualTo(HttpStatus.OK);
			assertThat(listStatus(url, owner)).as(list + " for the owner").isEqualTo(HttpStatus.OK);
		}

		ResponseEntity<UserSummaryResponse[]> seenByInsider = restTemplate.exchange(
				"/api/users/" + owner.userId() + "/followers", HttpMethod.GET,
				new HttpEntity<>(authHeaders(insider.accessToken())), UserSummaryResponse[].class);
		assertThat(seenByInsider.getBody()).extracting(UserSummaryResponse::username).containsExactly("private_insider");
	}

	@Test
	void anApprovedFollowerLosesAccessToTheListsWhenTheyUnfollow() {
		Account owner = register("private_owner2", "private_owner2@example.com");
		Account insider = register("private_insider2", "private_insider2@example.com");
		restTemplate.exchange("/api/users/me/privacy", HttpMethod.PATCH,
				new HttpEntity<>(new UpdatePrivacyRequest(true), authHeaders(owner.accessToken())),
				UserResponse.class);
		FollowResponse request = restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(insider.accessToken())), FollowResponse.class).getBody();
		restTemplate.exchange("/api/follow-requests/" + request.id() + "/approve", HttpMethod.POST,
				new HttpEntity<>(authHeaders(owner.accessToken())), String.class);
		String url = "/api/users/" + owner.userId() + "/followers";
		assertThat(listStatus(url, insider)).isEqualTo(HttpStatus.OK);

		restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.DELETE,
				new HttpEntity<>(authHeaders(insider.accessToken())), String.class);

		assertThat(listStatus(url, insider)).isEqualTo(HttpStatus.FORBIDDEN);
	}

	private HttpStatus listStatus(String url, Account viewer) {
		return (HttpStatus) restTemplate.exchange(url, HttpMethod.GET,
				new HttpEntity<>(authHeaders(viewer.accessToken())), String.class).getStatusCode();
	}

	@Test
	void thePendingRequestCountIgnoresAcceptedFollowsAndTracksApprovals() {
		Account owner = register("fr_cnt_owner", "fr_cnt_owner@example.com");
		Account a = register("fr_cnt_a", "fr_cnt_a@example.com");
		Account b = register("fr_cnt_b", "fr_cnt_b@example.com");
		Account other = register("fr_cnt_other", "fr_cnt_other@example.com");
		assertThat(pendingCount(owner)).isZero();

		// a public account's follows are accepted at once and are not requests
		restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(other.accessToken())), FollowResponse.class);
		assertThat(pendingCount(owner)).isZero();

		restTemplate.exchange("/api/users/me/privacy", HttpMethod.PATCH,
				new HttpEntity<>(new UpdatePrivacyRequest(true), authHeaders(owner.accessToken())), UserResponse.class);
		FollowResponse first = restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(a.accessToken())), FollowResponse.class).getBody();
		restTemplate.exchange("/api/users/" + owner.userId() + "/follow", HttpMethod.POST,
				new HttpEntity<>(authHeaders(b.accessToken())), FollowResponse.class);
		assertThat(pendingCount(owner)).isEqualTo(2);
		assertThat(pendingCount(a)).isZero(); // counts are per recipient

		restTemplate.exchange("/api/follow-requests/" + first.id() + "/approve", HttpMethod.POST,
				new HttpEntity<>(authHeaders(owner.accessToken())), String.class);
		assertThat(pendingCount(owner)).isEqualTo(1);
	}

	private long pendingCount(Account who) {
		return restTemplate.exchange("/api/follow-requests/count", HttpMethod.GET,
				new HttpEntity<>(authHeaders(who.accessToken())), PendingCountResponse.class).getBody().count();
	}

}
