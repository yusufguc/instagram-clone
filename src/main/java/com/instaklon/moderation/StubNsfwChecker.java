package com.instaklon.moderation;

import org.springframework.stereotype.Component;

/**
 * Always returns SAFE. Replaced by a real model service in the Docker block
 * (see ADR-0004) — everything downstream (queue, status transitions) is
 * built and tested against this stub first.
 */
@Component
public class StubNsfwChecker implements NsfwChecker {

	@Override
	public NsfwVerdict check(Long postId) {
		return NsfwVerdict.SAFE;
	}

}
