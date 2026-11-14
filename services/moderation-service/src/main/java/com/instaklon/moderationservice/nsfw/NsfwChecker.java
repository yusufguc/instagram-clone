package com.instaklon.moderationservice.nsfw;

public interface NsfwChecker {

	NsfwAssessment check(byte[] image);

}
