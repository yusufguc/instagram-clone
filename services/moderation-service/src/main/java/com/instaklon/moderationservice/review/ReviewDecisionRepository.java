package com.instaklon.moderationservice.review;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ReviewDecisionRepository extends JpaRepository<ReviewDecisionRecord, Long> {

	List<ReviewDecisionRecord> findByPostIdOrderByIdAsc(Long postId);

}
