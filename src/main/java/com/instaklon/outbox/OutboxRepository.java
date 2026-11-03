package com.instaklon.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {

	// SKIP LOCKED: another relay (a second instance of the API) that is already sending a row is not waited for
	// and not duplicated; it simply takes the next free rows.
	@Query(value = "select * from outbox_events where sent_at is null and failed_at is null order by id limit :batch for update skip locked",
			nativeQuery = true)
	List<OutboxEvent> lockUnsent(@Param("batch") int batch);

	@Query("select count(e) from OutboxEvent e where e.sentAt is null and e.failedAt is null")
	long countUnsent();

	@Query("select min(e.createdAt) from OutboxEvent e where e.sentAt is null and e.failedAt is null")
	Instant oldestUnsentCreatedAt();

	@Modifying
	@Query("delete from OutboxEvent e where e.sentAt is not null and e.sentAt < :before")
	int deleteSentBefore(@Param("before") Instant before);

}
