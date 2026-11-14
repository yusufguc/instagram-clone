package com.instaklon.moderationservice.nsfw;

import com.instaklon.events.moderation.ModerationVerdict;

/** The model's unsafe score and the verdict it maps to. */
public record NsfwAssessment(double score, ModerationVerdict verdict) {
}
