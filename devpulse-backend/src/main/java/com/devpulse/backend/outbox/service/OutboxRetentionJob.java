package com.devpulse.backend.outbox.service;

import com.devpulse.backend.outbox.config.OutboxProperties;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Scheduled retention purge for published outbox events.
 *
 * <p>Coordinates atomically with analytics rebuild startup via the transaction-scoped PostgreSQL
 * advisory lock {@code hashtext('devpulse_outbox_retention_rebuild')} inside a single transaction
 * covering both the active-rebuild check and the bounded {@code FOR UPDATE SKIP LOCKED} delete.
 */
@Component
public class OutboxRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(OutboxRetentionJob.class);

    private final OutboxEventRepository outboxEventRepository;
    private final OutboxProperties properties;
    private final TransactionTemplate transactionTemplate;

    public OutboxRetentionJob(
            OutboxEventRepository outboxEventRepository,
            OutboxProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.properties = properties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${app.outbox.retention-interval-ms:3600000}")
    public void scheduledRetention() {
        if (!properties.isEnabled() || !properties.isRetentionEnabled()) {
            return;
        }
        purgeExpiredOutboxEvents();
    }

    public int purgeExpiredOutboxEvents() {
        return purgeExpiredOutboxEvents(Instant.now());
    }

    public int purgeExpiredOutboxEvents(Instant now) {
        long effectiveHours = properties.getEffectiveRetentionHours();
        Instant cutoff = now.minus(effectiveHours, ChronoUnit.HOURS);
        int batchSize = properties.getRetentionBatchSize();

        try {
            Integer deleted = transactionTemplate.execute(status -> {
                outboxEventRepository.acquireRetentionRebuildCoordinationLock();

                if (outboxEventRepository.analyticsRebuildRunsTableExists()) {
                    if (outboxEventRepository.countActiveAnalyticsRebuilds() > 0) {
                        log.info("Skipping outbox retention purge because an analytics rebuild is currently RUNNING");
                        return 0;
                    }
                } else {
                    log.debug("analytics.rebuild_runs not present; relying on minimum outbox retention window");
                }

                return outboxEventRepository.deletePublishedBatchBefore(cutoff, batchSize);
            });
            int count = deleted != null ? deleted : 0;
            if (count > 0) {
                log.info(
                        "Purged {} published outbox event(s) older than {}h (cutoff={})",
                        count,
                        effectiveHours,
                        cutoff
                );
            }
            return count;
        } catch (DataAccessException ex) {
            log.warn("Outbox retention purge skipped due to database error: {}", ex.getMessage());
            return 0;
        }
    }
}
