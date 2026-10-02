package com.instaklon.moderation;

public interface NsfwChecker {

	NsfwVerdict check(Long postId);

}
