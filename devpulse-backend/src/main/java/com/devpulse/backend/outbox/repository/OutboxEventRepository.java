package com.devpulse.backend.outbox.repository;

import com.devpulse.backend.outbox.entity.OutboxEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link OutboxEvent} with PostgreSQL SKIP LOCKED batch claiming.
 */
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    @Query(value = """
            SELECT * FROM outbox_events
            WHERE status = 'PENDING'
              AND next_attempt_at <= :now
            ORDER BY next_attempt_at ASC, created_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> findEligibleForClaim(@Param("now") Instant now, @Param("batchSize") int batchSize);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE outbox_events
            SET status = 'PENDING',
                locked_at = NULL,
                locked_by = NULL,
                next_attempt_at = :now
            WHERE status = 'PROCESSING'
              AND locked_at < :staleBefore
            """, nativeQuery = true)
    int recoverAbandonedProcessing(@Param("staleBefore") Instant staleBefore, @Param("now") Instant now);

    List<OutboxEvent> findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(String aggregateType, UUID aggregateId);

    List<OutboxEvent> findByEventTypeOrderByCreatedAtAsc(String eventType);
}
