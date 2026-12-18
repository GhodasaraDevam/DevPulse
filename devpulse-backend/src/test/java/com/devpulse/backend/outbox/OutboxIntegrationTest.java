package com.devpulse.backend.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.auth.entity.RefreshToken;
import com.devpulse.backend.auth.repository.RefreshTokenRepository;
import com.devpulse.backend.outbox.config.OutboxProperties;
import com.devpulse.backend.outbox.dto.DomainEventEnvelope;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.entity.OutboxEvent;
import com.devpulse.backend.outbox.entity.OutboxStatus;
import com.devpulse.backend.outbox.publisher.OutboxPublisher;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(properties = {
        "app.outbox.enabled=false",
        "spring.task.scheduling.enabled=false",
        "app.websocket.bridge-enabled=false",
        "app.notification.consumer-enabled=false",
        "app.outbox.exchange=devpulse.test.outbox.events",
        "app.outbox.queue=devpulse.test.outbox.queue",
        "app.outbox.dead-letter-exchange=devpulse.test.outbox.dlx",
        "app.outbox.dead-letter-queue=devpulse.test.outbox.dlq",
        "app.notification.queue=devpulse.test.outbox.notifications.queue"
})
@ActiveProfiles("dev")
class OutboxIntegrationTest {

    private static final String ADMIN_EMAIL = "outbox.admin@devpulse.local";
    private static final String PASSWORD = "StrongPassword123";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private OutboxEventService outboxEventService;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private OutboxProperties outboxProperties;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private MockMvc mockMvc;
    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        transactionTemplate = new TransactionTemplate(transactionManager);
        cleanupTestData();
        purgeQueue();
    }

    @AfterEach
    void tearDown() {
        cleanupTestData();
        purgeQueue();
    }

    private void purgeQueue() {
        try {
            RabbitAdmin admin = new RabbitAdmin(rabbitTemplate.getConnectionFactory());
            admin.purgeQueue(outboxProperties.getQueue(), true);
        } catch (Exception ignored) {
        }
    }

    private void cleanupTestData() {
        outboxEventRepository.deleteAll();

        userRepository.findByEmailIgnoreCase(ADMIN_EMAIL).ifPresent(user -> {
            List<Workspace> ownedWorkspaces = workspaceRepository.findAll().stream()
                    .filter(w -> w.getCreatedBy().getId().equals(user.getId()))
                    .toList();
            workspaceRepository.deleteAll(ownedWorkspaces);

            List<RefreshToken> tokens = refreshTokenRepository.findAll().stream()
                    .filter(t -> t.getUser().getId().equals(user.getId()))
                    .toList();
            refreshTokenRepository.deleteAll(tokens);

            userRepository.delete(user);
        });
    }

    @Test
    void transactionalGuaranteesAndNoOpAndFailurePrevention() throws Exception {
        // 1. OutboxEventService cannot be called outside an active transaction
        assertThatThrownBy(() -> outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE,
                UUID.randomUUID(),
                DomainEventTypes.ISSUE_CREATED,
                Map.of("key", "value")
        )).isInstanceOf(IllegalTransactionStateException.class);

        // 2. Rollback removes the outbox event atomically
        UUID rolledBackId = UUID.randomUUID();
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
            outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_ISSUE,
                    rolledBackId,
                    DomainEventTypes.ISSUE_CREATED,
                    Map.of("issueId", rolledBackId.toString())
            );
            throw new RuntimeException("Simulated business failure");
        })).isInstanceOf(RuntimeException.class);
        assertThat(outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                DomainEventTypes.AGGREGATE_ISSUE, rolledBackId
        )).isEmpty();

        // 3. Successful business operations emit events; no-op updates & failed operations do not
        String token = registerAndGetToken("Outbox Admin", ADMIN_EMAIL);
        String workspaceId = createWorkspace(token, "Outbox Workspace", "outbox-ws");

        // No-op workspace update (same name & description) must NOT emit WORKSPACE_UPDATED
        mockMvc.perform(patch("/api/v1/workspaces/" + workspaceId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Outbox Workspace",
                                  "description": "Test workspace"
                                }
                                """))
                .andExpect(status().isOk());

        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.WORKSPACE_UPDATED))
                .isEmpty();

        String projectId = createProject(token, workspaceId, "Outbox Project", "OBX");
        // No-op project status update (PLANNED -> PLANNED) must NOT emit PROJECT_STATUS_CHANGED
        mockMvc.perform(patch("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "status": "PLANNED" }
                                """))
                .andExpect(status().isOk());

        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.PROJECT_STATUS_CHANGED))
                .isEmpty();

        String issueId = createIssue(token, workspaceId, projectId, "Outbox Issue");

        // Failed status transition (BACKLOG -> DONE is not allowed) must NOT emit ISSUE_STATUS_CHANGED
        mockMvc.perform(patch("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/issues/" + issueId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "status": "DONE" }
                                """))
                .andExpect(status().isConflict());

        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.ISSUE_STATUS_CHANGED))
                .isEmpty();

        // Verify committed events are PENDING in outbox_events
        List<OutboxEvent> allEvents = outboxEventRepository.findAll();
        assertThat(allEvents).extracting(OutboxEvent::getEventType)
                .containsExactlyInAnyOrder(
                        DomainEventTypes.WORKSPACE_CREATED,
                        DomainEventTypes.PROJECT_CREATED,
                        DomainEventTypes.ISSUE_CREATED
                );
        assertThat(allEvents).allMatch(e -> e.getStatus() == OutboxStatus.PENDING);
    }

    @Test
    void publisherDeliversPersistentConfirmedMessagesToRabbitMqWithIdempotencyHeaders() throws Exception {
        String token = registerAndGetToken("Outbox Admin", ADMIN_EMAIL);
        String workspaceId = createWorkspace(token, "Delivery Workspace", "deliv-ws");
        String projectId = createProject(token, workspaceId, "Delivery Project", "DLV");
        String issueId = createIssue(token, workspaceId, projectId, "Delivery Issue");

        int published = outboxPublisher.publishPendingBatch();
        assertThat(published).isEqualTo(3);

        List<OutboxEvent> issueEvents = outboxEventRepository.findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(
                DomainEventTypes.AGGREGATE_ISSUE, UUID.fromString(issueId)
        );
        assertThat(issueEvents).hasSize(1);
        OutboxEvent issueEvent = issueEvents.get(0);
        assertThat(issueEvent.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(issueEvent.getPublishedAt()).isNotNull();
        assertThat(issueEvent.getLockedAt()).isNull();
        assertThat(issueEvent.getLockedBy()).isNull();

        // Consume all 3 messages from real RabbitMQ queue and verify the ISSUE_CREATED message
        Message issueMessage = null;
        for (int i = 0; i < 3; i++) {
            Message msg = rabbitTemplate.receive(outboxProperties.getQueue(), 5000);
            assertThat(msg).isNotNull();
            if (issueEvent.getId().toString().equals(msg.getMessageProperties().getMessageId())) {
                issueMessage = msg;
            }
        }
        assertThat(issueMessage).isNotNull();
        assertThat(issueMessage.getMessageProperties().getReceivedDeliveryMode())
                .isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(issueMessage.getMessageProperties().getReceivedRoutingKey())
                .isEqualTo("devpulse.issue.ISSUE_CREATED");
        assertThat(issueMessage.getMessageProperties().getHeaders())
                .containsEntry("eventId", issueEvent.getId().toString())
                .containsEntry("eventType", DomainEventTypes.ISSUE_CREATED)
                .containsEntry("aggregateType", DomainEventTypes.AGGREGATE_ISSUE)
                .containsEntry("aggregateId", issueId)
                .containsEntry("eventVersion", 1);

        Object converted = rabbitTemplate.getMessageConverter().fromMessage(issueMessage);
        assertThat(converted).isInstanceOf(DomainEventEnvelope.class);
        DomainEventEnvelope envelope = (DomainEventEnvelope) converted;
        assertThat(envelope.eventId()).isEqualTo(issueEvent.getId());
        assertThat(envelope.eventType()).isEqualTo(DomainEventTypes.ISSUE_CREATED);
        assertThat(envelope.aggregateId()).isEqualTo(UUID.fromString(issueId));
        assertThat(envelope.payload()).containsEntry("issueKey", "DLV-1");
    }

    @Test
    void concurrentSkipLockedClaimingAndRecoveryAndFailureBackoff() throws Exception {
        UUID aggId = UUID.randomUUID();
        OutboxEvent event1 = transactionTemplate.execute(status -> outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE, aggId, DomainEventTypes.ISSUE_CREATED, Map.of("seq", 1)
        ));

        // 1. Concurrent FOR UPDATE SKIP LOCKED: Thread 1 holds lock while Thread 2 polls -> Thread 2 gets 0 rows
        CountDownLatch thread1Locked = new CountDownLatch(1);
        CountDownLatch releaseThread1 = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<List<OutboxEvent>> f1 = executor.submit(() -> transactionTemplate.execute(status -> {
                List<OutboxEvent> claimed = outboxEventRepository.findEligibleForClaim(Instant.now(), 10);
                thread1Locked.countDown();
                try {
                    releaseThread1.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
                return claimed;
            }));

            assertThat(thread1Locked.await(5, TimeUnit.SECONDS)).isTrue();

            Future<List<OutboxEvent>> f2 = executor.submit(() -> transactionTemplate.execute(status ->
                    outboxEventRepository.findEligibleForClaim(Instant.now(), 10)
            ));

            List<OutboxEvent> secondClaim = f2.get(5, TimeUnit.SECONDS);
            releaseThread1.countDown();
            List<OutboxEvent> firstClaim = f1.get(5, TimeUnit.SECONDS);

            assertThat(firstClaim).hasSize(1);
            assertThat(secondClaim).isEmpty();
        } finally {
            executor.shutdownNow();
        }

        // 2. Unroutable message is returned by broker and NOT marked PUBLISHED; retries and reaches FAILED
        for (int attempt = 1; attempt <= outboxProperties.getMaxAttempts(); attempt++) {
            OutboxEvent current = outboxEventRepository.findById(event1.getId()).orElseThrow();
            boolean success = outboxPublisher.publishSingleEvent(current, "amq.topic");
            assertThat(success).isFalse();

            OutboxEvent updated = outboxEventRepository.findById(event1.getId()).orElseThrow();
            assertThat(updated.getAttempts()).isEqualTo(attempt);
            assertThat(updated.getLastError()).contains("Unroutable message returned by broker");
            if (attempt < outboxProperties.getMaxAttempts()) {
                assertThat(updated.getStatus()).isEqualTo(OutboxStatus.PENDING);
                assertThat(updated.getNextAttemptAt()).isAfter(Instant.now().minusSeconds(1));
            } else {
                assertThat(updated.getStatus()).isEqualTo(OutboxStatus.FAILED);
            }
        }

        // 3. Abandoned PROCESSING event recovery + duplicate delivery preserves same eventId
        OutboxEvent abandoned = transactionTemplate.execute(status -> {
            OutboxEvent e = outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_PROJECT, aggId, DomainEventTypes.PROJECT_CREATED, Map.of("seq", 2)
            );
            e.setStatus(OutboxStatus.PROCESSING);
            e.setLockedBy("crashed-worker");
            e.setLockedAt(Instant.now().minusSeconds(outboxProperties.getLockTimeoutSeconds() + 30));
            return outboxEventRepository.saveAndFlush(e);
        });

        int recovered = outboxPublisher.recoverAbandonedProcessingEvents();
        assertThat(recovered).isEqualTo(1);

        OutboxEvent afterRecovery = outboxEventRepository.findById(abandoned.getId()).orElseThrow();
        assertThat(afterRecovery.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(afterRecovery.getLockedAt()).isNull();
        assertThat(afterRecovery.getLockedBy()).isNull();

        // Publish twice to verify duplicate delivery carries identical eventId / messageId
        assertThat(outboxPublisher.publishSingleEvent(afterRecovery, outboxProperties.getExchange())).isTrue();
        assertThat(outboxPublisher.publishSingleEvent(afterRecovery, outboxProperties.getExchange())).isTrue();

        Message firstDelivery = rabbitTemplate.receive(outboxProperties.getQueue(), 5000);
        Message secondDelivery = rabbitTemplate.receive(outboxProperties.getQueue(), 5000);
        assertThat(firstDelivery).isNotNull();
        assertThat(secondDelivery).isNotNull();
        assertThat(firstDelivery.getMessageProperties().getMessageId()).isEqualTo(abandoned.getId().toString());
        assertThat(secondDelivery.getMessageProperties().getMessageId()).isEqualTo(abandoned.getId().toString());
    }

    private String registerAndGetToken(String fullName, String email) throws Exception {
        String body = """
                {
                  "fullName": "%s",
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(fullName, email, PASSWORD);

        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        return extractJsonField(result.getResponse().getContentAsString(), "accessToken");
    }

    private String createWorkspace(String token, String name, String slug) throws Exception {
        String body = """
                {
                  "name": "%s",
                  "slug": "%s",
                  "description": "Test workspace"
                }
                """.formatted(name, slug);

        MvcResult result = mockMvc.perform(post("/api/v1/workspaces")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        return extractJsonField(result.getResponse().getContentAsString(), "id");
    }

    private String createProject(String token, String workspaceId, String name, String key) throws Exception {
        String body = """
                {
                  "name": "%s",
                  "projectKey": "%s",
                  "description": "Test project"
                }
                """.formatted(name, key);

        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        return extractJsonField(result.getResponse().getContentAsString(), "id");
    }

    private String createIssue(String token, String workspaceId, String projectId, String title) throws Exception {
        String body = """
                {
                  "title": "%s",
                  "description": "Issue description",
                  "issueType": "TASK",
                  "priority": "MEDIUM"
                }
                """.formatted(title);

        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        return extractJsonField(result.getResponse().getContentAsString(), "id");
    }

    private String extractJsonField(String json, String fieldName) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(fieldName) + "\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        assertThat(matcher.find()).as("Field %s in JSON: %s", fieldName, json).isTrue();
        return matcher.group(1);
    }
}
