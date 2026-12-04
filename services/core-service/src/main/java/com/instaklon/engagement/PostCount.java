package com.instaklon.engagement;

/** One row of a "count per post" query. */
public interface PostCount {

	Long getPostId();

	Long getTotal();

}
