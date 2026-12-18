package com.devpulse.backend.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.devpulse.backend.outbox.config.OutboxProperties;
import com.devpulse.backend.outbox.dto.DomainEventEnvelope;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.entity.OutboxEvent;
import com.devpulse.backend.outbox.entity.OutboxStatus;
import com.devpulse.backend.outbox.publisher.OutboxPublisher;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.outbox.service.OutboxRetentionJob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {
        "app.outbox.enabled=false",
        "app.outbox.retention-enabled=false",
        "app.websocket.bridge-enabled=false",
        "app.notification.consumer-enabled=false",
        "app.outbox.exchange=devpulse.test.outbox.ordering.events",
        "app.outbox.queue=devpulse.test.outbox.ordering.queue",
        "app.outbox.dead-letter-exchange=devpulse.test.outbox.ordering.dlx",
        "app.outbox.dead-letter-queue=devpulse.test.outbox.ordering.dlq",
        "app.notification.queue=devpulse.test.outbox.ordering.notifications.queue"
})
@ActiveProfiles("dev")
class OutboxOrderingAndRetentionIntegrationTest {

    @Autowired
    private OutboxEventService outboxEventService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private OutboxRetentionJob outboxRetentionJob;

    @Autowired
    private OutboxProperties outboxProperties;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private RabbitAdmin rabbitAdmin;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        transactionTemplate = new TransactionTemplate(transactionManager);
        cleanup();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    private void cleanup() {
        jdbcTemplate.execute("TRUNCATE TABLE outbox_events, outbox_aggregate_sequences CASCADE");
        try {
            rabbitAdmin.purgeQueue(outboxProperties.getQueue(), true);
            rabbitAdmin.purgeQueue(outboxProperties.getDeadLetterQueue(), true);
        } catch (Exception ignored) {
        }
    }

    @Test
    void concurrentUpdatesToSameAggregateAssignMonotonicSequencesAndPublishInEnvelope() throws Exception {
        UUID aggregateId = UUID.randomUUID();
        int threadCount = 8;
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        List<Future<Long>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    startLatch.await(5, TimeUnit.SECONDS);
                    return transactionTemplate.execute(status -> {
                        OutboxEvent ev = outboxEventService.recordEvent(
                                DomainEventTypes.AGGREGATE_ISSUE,
                                aggregateId,
                                DomainEventTypes.ISSUE_UPDATED,
                                Map.of("issueId", aggregateId.toString(), "step", idx)
                        );
                        return ev.getAggregateSequence();
                    });
                }));
            }
            startLatch.countDown();

            Set<Long> observedSequences = new HashSet<>();
            for (Future<Long> f : futures) {
                Long seq = f.get(10, TimeUnit.SECONDS);
                assertThat(seq).isNotNull().isPositive();
                observedSequences.add(seq);
            }
            assertThat(observedSequences).containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L);
        } finally {
            executor.shutdownNow();
        }

        int published = outboxPublisher.publishPendingBatch();
        assertThat(published).isEqualTo(threadCount);

        Set<Long> envelopeSequences = new HashSet<>();
        for (int i = 0; i < threadCount; i++) {
            Message msg = rabbitTemplate.receive(outboxProperties.getQueue(), 5000);
            assertThat(msg).isNotNull();
            Object converted = rabbitTemplate.getMessageConverter().fromMessage(msg);
            assertThat(converted).isInstanceOf(DomainEventEnvelope.class);
            DomainEventEnvelope envelope = (DomainEventEnvelope) converted;
            assertThat(envelope.aggregateSequence()).isNotNull();
            envelopeSequences.add(envelope.aggregateSequence());
        }
        assertThat(envelopeSequences).containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L);
    }

    @Test
    void independentAggregatesMaintainIndependentMonotonicSequences() {
        UUID aggA = UUID.randomUUID();
        UUID aggB = UUID.randomUUID();

        Long a1 = transactionTemplate.execute(s -> outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE, aggA, DomainEventTypes.ISSUE_CREATED, Map.of("a", 1)
        ).getAggregateSequence());
        Long b1 = transactionTemplate.execute(s -> outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE, aggB, DomainEventTypes.ISSUE_CREATED, Map.of("b", 1)
        ).getAggregateSequence());
        Long a2 = transactionTemplate.execute(s -> outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE, aggA, DomainEventTypes.ISSUE_UPDATED, Map.of("a", 2)
        ).getAggregateSequence());

        assertThat(a1).isEqualTo(1L);
        assertThat(b1).isEqualTo(1L);
        assertThat(a2).isEqualTo(2L);
    }

    @Test
    void retentionEnforcesMinimumWindowAndSkipsDuringActiveRebuild() {
        UUID aggId = UUID.randomUUID();
        Instant now = Instant.now();

        OutboxEvent oldPublished = transactionTemplate.execute(s -> outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE, aggId, DomainEventTypes.ISSUE_CREATED, Map.of("k", "old")
        ));
        OutboxEvent recentPublished = transactionTemplate.execute(s -> outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE, aggId, DomainEventTypes.ISSUE_UPDATED, Map.of("k", "recent")
        ));
        OutboxEvent oldPending = transactionTemplate.execute(s -> outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE, aggId, DomainEventTypes.ISSUE_UPDATED, Map.of("k", "pending")
        ));

        // Mark two as PUBLISHED with timestamps: one 200h old (past 168h retention), one 12h old (within 24h minimum)
        transactionTemplate.executeWithoutResult(s -> {
            jdbcTemplate.update(
                    "UPDATE outbox_events SET status = 'PUBLISHED', published_at = ? WHERE id = ?",
                    java.sql.Timestamp.from(now.minus(200, ChronoUnit.HOURS)),
                    oldPublished.getId()
            );
            jdbcTemplate.update(
                    "UPDATE outbox_events SET status = 'PUBLISHED', published_at = ? WHERE id = ?",
                    java.sql.Timestamp.from(now.minus(12, ChronoUnit.HOURS)),
                    recentPublished.getId()
            );
            assertThat(oldPending.getStatus()).isEqualTo(OutboxStatus.PENDING);
        });

        // Even if retentionHours is lowered to 1h, minimumRetentionHours=24h prevents purging the 12h-old row
        long prevRetentionHours = outboxProperties.getRetentionHours();
        outboxProperties.setRetentionHours(1);
        try {
            assertThat(outboxProperties.getEffectiveRetentionHours()).isEqualTo(24L);

            // Simulate active analytics rebuild in analytics.rebuild_runs if schema exists
            boolean hasAnalyticsRebuildRuns = Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = 'analytics' AND table_name = 'rebuild_runs')",
                    Boolean.class
            ));
            UUID rebuildRunId = UUID.randomUUID();
            if (hasAnalyticsRebuildRuns) {
                jdbcTemplate.update(
                        "INSERT INTO analytics.rebuild_runs (id, status, batch_size, started_at, updated_at) VALUES (?, 'RUNNING', 500, NOW(), NOW())",
                        rebuildRunId
                );
                int skipped = outboxRetentionJob.purgeExpiredOutboxEvents(now);
                assertThat(skipped).isZero();
                assertThat(outboxEventRepository.findById(oldPublished.getId())).isPresent();

                jdbcTemplate.update("DELETE FROM analytics.rebuild_runs WHERE id = ?", rebuildRunId);
            }

            int deleted = outboxRetentionJob.purgeExpiredOutboxEvents(now);
            assertThat(deleted).isEqualTo(1);
            assertThat(outboxEventRepository.findById(oldPublished.getId())).isEmpty();
            assertThat(outboxEventRepository.findById(recentPublished.getId())).isPresent();
            assertThat(outboxEventRepository.findById(oldPending.getId())).isPresent();

            // Subsequent sequence for the same aggregate continues monotonically from outbox_aggregate_sequences (4, not 1)
            Long nextSeq = transactionTemplate.execute(s -> outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_ISSUE, aggId, DomainEventTypes.ISSUE_UPDATED, Map.of("k", "after_purge")
            ).getAggregateSequence());
            assertThat(nextSeq).isEqualTo(4L);
        } finally {
            outboxProperties.setRetentionHours(prevRetentionHours);
        }
    }

    @Test
    void retentionBlocksOnRebuildCoordinationLockAndReleasesOnRollbackOrCommit() throws Exception {
        UUID aggId = UUID.randomUUID();
        Instant now = Instant.now();
        OutboxEvent oldPublished = transactionTemplate.execute(s -> outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE, aggId, DomainEventTypes.ISSUE_CREATED, Map.of("k", "lock-test")
        ));
        transactionTemplate.executeWithoutResult(s -> jdbcTemplate.update(
                "UPDATE outbox_events SET status = 'PUBLISHED', published_at = ? WHERE id = ?",
                Timestamp.from(now.minus(200, ChronoUnit.HOURS)),
                oldPublished.getId()
        ));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection conn1 = dataSource.getConnection()) {
            conn1.setAutoCommit(false);
            try (PreparedStatement lockStmt = conn1.prepareStatement(
                    "SELECT pg_advisory_xact_lock(hashtext('devpulse_outbox_retention_rebuild'))"
            )) {
                lockStmt.execute();
            }

            // Launch retention on a second connection; it must block until conn1 rolls back
            Future<Integer> retentionFuture = executor.submit(() -> outboxRetentionJob.purgeExpiredOutboxEvents(now));

            // Wait deterministically until pg_locks shows the retention session waiting on the advisory lock
            boolean waitingObserved = false;
            for (int i = 0; i < 50; i++) {
                Integer waitingCount = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted",
                        Integer.class
                );
                if (waitingCount != null && waitingCount > 0) {
                    waitingObserved = true;
                    break;
                }
                Thread.sleep(20);
            }
            assertThat(waitingObserved).isTrue();
            assertThat(retentionFuture.isDone()).isFalse();

            // Rollback conn1 -> releases advisory lock -> retention proceeds and deletes the expired row
            conn1.rollback();
            Integer deleted = retentionFuture.get(5, TimeUnit.SECONDS);
            assertThat(deleted).isEqualTo(1);
            assertThat(outboxEventRepository.findById(oldPublished.getId())).isEmpty();
        } finally {
            executor.shutdownNow();
        }
    }
}
