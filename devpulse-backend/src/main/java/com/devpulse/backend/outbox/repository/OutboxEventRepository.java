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

    @Query(value = """
            INSERT INTO outbox_aggregate_sequences (aggregate_type, aggregate_id, last_sequence, updated_at)
            VALUES (:aggregateType, :aggregateId, 1, CURRENT_TIMESTAMP)
            ON CONFLICT (aggregate_type, aggregate_id)
            DO UPDATE SET last_sequence = outbox_aggregate_sequences.last_sequence + 1,
                          updated_at = CURRENT_TIMESTAMP
            RETURNING last_sequence
            """, nativeQuery = true)
    long nextAggregateSequence(
            @Param("aggregateType") String aggregateType,
            @Param("aggregateId") UUID aggregateId
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            DELETE FROM outbox_events
            WHERE id IN (
                SELECT id FROM outbox_events
                WHERE status = 'PUBLISHED'
                  AND published_at IS NOT NULL
                  AND published_at < :cutoff
                ORDER BY published_at ASC
                LIMIT :batchSize
                FOR UPDATE SKIP LOCKED
            )
            """, nativeQuery = true)
    int deletePublishedBatchBefore(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    @Query(value = """
            SELECT pg_advisory_xact_lock(hashtext('devpulse_outbox_retention_rebuild'))
            """, nativeQuery = true)
    void acquireRetentionRebuildCoordinationLock();

    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM information_schema.tables
                WHERE table_schema = 'analytics' AND table_name = 'rebuild_runs'
            )
            """, nativeQuery = true)
    boolean analyticsRebuildRunsTableExists();

    @Query(value = """
            SELECT COUNT(*) FROM analytics.rebuild_runs
            WHERE status = 'RUNNING'
            """, nativeQuery = true)
    long countActiveAnalyticsRebuilds();

    List<OutboxEvent> findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(String aggregateType, UUID aggregateId);

    List<OutboxEvent> findByEventTypeOrderByCreatedAtAsc(String eventType);
}
