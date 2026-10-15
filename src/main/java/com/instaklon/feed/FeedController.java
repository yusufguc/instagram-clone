package com.instaklon.feed;

import com.instaklon.common.security.UserPrincipal;
import com.instaklon.post.dto.PostResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class FeedController {

	private final FeedService feedService;

	public FeedController(FeedService feedService) {
		this.feedService = feedService;
	}

	@GetMapping("/api/feed")
	public List<PostResponse> feed(@AuthenticationPrincipal UserPrincipal principal,
			@RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) Long before) {
		return feedService.getFeed(principal.getUserId(), limit, before);
	}

	@GetMapping("/api/discover")
	public List<PostResponse> discover(@AuthenticationPrincipal UserPrincipal principal,
			@RequestParam(defaultValue = "20") int limit) {
		return feedService.getDiscover(principal.getUserId(), limit);
	}

}
