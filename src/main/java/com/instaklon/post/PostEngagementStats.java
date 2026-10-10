package com.instaklon.post;

import java.util.Collection;
import java.util.Map;
import java.util.Set;

/**
 * What a post card needs from engagement (likes, comments), asked for many
 * posts at once so a list of N posts costs a fixed number of queries. Defined
 * here and implemented in the engagement package, which already depends on
 * post, so post never depends back on engagement.
 */
public interface PostEngagementStats {

	/** Posts without likes are simply absent from the map. */
	Map<Long, Long> likeCounts(Collection<Long> postIds);

	Set<Long> likedByViewer(Long viewerId, Collection<Long> postIds);

	/** Posts without comments are simply absent from the map. */
	Map<Long, Long> commentCounts(Collection<Long> postIds);

}
