package com.devpulse.backend.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devpulse.backend.auth.entity.RefreshToken;
import com.devpulse.backend.auth.repository.RefreshTokenRepository;
import com.devpulse.backend.issue.dto.CreateIssueRequest;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.service.IssueService;
import com.devpulse.backend.outbox.config.OutboxProperties;
import com.devpulse.backend.outbox.dto.DomainEventEnvelope;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.entity.OutboxEvent;
import com.devpulse.backend.outbox.publisher.OutboxPublisher;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import com.devpulse.backend.project.dto.CreateProjectRequest;
import com.devpulse.backend.project.dto.ProjectResponse;
import com.devpulse.backend.project.service.ProjectService;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.websocket.dto.WorkspaceWebSocketEvent;
import com.devpulse.backend.workspace.dto.CreateWorkspaceRequest;
import com.devpulse.backend.workspace.dto.WorkspaceResponse;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import com.devpulse.backend.workspace.service.WorkspaceService;
import java.lang.reflect.Type;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.outbox.enabled=false",
                "app.websocket.bridge-enabled=true",
                "app.notification.consumer-enabled=false",
                "app.outbox.exchange=devpulse.test.ws.events",
                "app.outbox.queue=devpulse.test.ws.queue",
                "app.outbox.dead-letter-exchange=devpulse.test.ws.dlx",
                "app.outbox.dead-letter-queue=devpulse.test.ws.dlq",
                "app.notification.queue=devpulse.test.ws.notifications.queue"
        }
)
@ActiveProfiles("dev")
class WebSocketIntegrationTest {

    private static final String ADMIN_EMAIL = "ws.admin@devpulse.local";
    private static final String OUTSIDER_EMAIL = "ws.outsider@devpulse.local";
    private static final List<String> TEST_EMAILS = List.of(ADMIN_EMAIL, OUTSIDER_EMAIL);

    @LocalServerPort
    private int port;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private WorkspaceService workspaceService;

    @Autowired
    private ProjectService projectService;

    @Autowired
    private IssueService issueService;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private OutboxProperties outboxProperties;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    private WebSocketStompClient stompClient;

    @BeforeEach
    void setUp() {
        stompClient = new WebSocketStompClient(new StandardWebSocketClient());
        stompClient.setMessageConverter(new JacksonJsonMessageConverter());
        cleanupTestData();
        purgeQueues();
    }

    @AfterEach
    void tearDown() {
        if (stompClient != null) {
            stompClient.stop();
        }
        cleanupTestData();
        purgeQueues();
    }

    private void purgeQueues() {
        try {
            RabbitAdmin admin = new RabbitAdmin(rabbitTemplate.getConnectionFactory());
            admin.purgeQueue(outboxProperties.getQueue(), true);
            admin.purgeQueue(outboxProperties.getDeadLetterQueue(), true);
        } catch (Exception ignored) {
        }
    }

    private void cleanupTestData() {
        outboxEventRepository.deleteAll();

        List<User> testUsers = TEST_EMAILS.stream()
                .map(userRepository::findByEmailIgnoreCase)
                .flatMap(java.util.Optional::stream)
                .toList();
        if (testUsers.isEmpty()) {
            return;
        }
        List<UUID> userIds = testUsers.stream().map(User::getId).toList();

        List<Workspace> owned = workspaceRepository.findAll().stream()
                .filter(w -> userIds.contains(w.getCreatedBy().getId()))
                .toList();
        workspaceRepository.deleteAll(owned);

        List<RefreshToken> tokens = refreshTokenRepository.findAll().stream()
                .filter(t -> userIds.contains(t.getUser().getId()))
                .toList();
        refreshTokenRepository.deleteAll(tokens);

        userRepository.deleteAll(testUsers);
    }

    @Test
    void stompConnectAuthenticationRejectsMissingInvalidExpiredAndInactiveUsers() throws Exception {
        User admin = createUser("WS Admin", ADMIN_EMAIL, true);
        String validToken = issueJwt(admin.getId(), Instant.now().plusSeconds(300));
        String expiredToken = issueJwt(admin.getId(), Instant.now().minusSeconds(60));

        // 1. Valid JWT succeeds
        StompSession session = connectWithToken(validToken);
        assertThat(session.isConnected()).isTrue();
        session.disconnect();

        // 2. Missing token is rejected
        assertThatThrownBy(() -> connectWithToken(null)).isInstanceOf(Exception.class);

        // 3. Invalid token is rejected
        assertThatThrownBy(() -> connectWithToken("not-a-valid-jwt")).isInstanceOf(Exception.class);

        // 4. Expired token is rejected
        assertThatThrownBy(() -> connectWithToken(expiredToken)).isInstanceOf(Exception.class);

        // 5. Inactive user is rejected
        admin.setActive(false);
        userRepository.saveAndFlush(admin);
        assertThatThrownBy(() -> connectWithToken(validToken)).isInstanceOf(Exception.class);
    }

    @Test
    void subscriptionAuthorizationBlocksNonMembersInvalidIdsAndArbitraryDestinations() throws Exception {
        User admin = createUser("WS Admin", ADMIN_EMAIL, true);
        User outsider = createUser("WS Outsider", OUTSIDER_EMAIL, true);

        WorkspaceResponse adminWs = workspaceService.createWorkspace(
                admin.getId(), new CreateWorkspaceRequest("Admin WS", "ws-authz-admin"));
        WorkspaceResponse outsiderWs = workspaceService.createWorkspace(
                outsider.getId(), new CreateWorkspaceRequest("Outsider WS", "ws-authz-out"));

        String outsiderToken = issueJwt(outsider.getId(), Instant.now().plusSeconds(300));

        // Outsider tries to subscribe to Admin's workspace -> STOMP ERROR / disconnect
        BlockingQueue<Throwable> errors = new LinkedBlockingQueue<>();
        StompSession outsiderSession = connectWithToken(outsiderToken, errors);
        outsiderSession.subscribe("/topic/workspaces/" + adminWs.id() + "/events", new NoOpFrameHandler());
        assertThat(errors.poll(5, TimeUnit.SECONDS)).isNotNull();

        // Invalid workspace ID is rejected
        BlockingQueue<Throwable> invalidIdErrors = new LinkedBlockingQueue<>();
        StompSession session2 = connectWithToken(outsiderToken, invalidIdErrors);
        session2.subscribe("/topic/workspaces/not-a-uuid/events", new NoOpFrameHandler());
        assertThat(invalidIdErrors.poll(5, TimeUnit.SECONDS)).isNotNull();

        // Unrestricted /topic/** or private user destination is rejected
        BlockingQueue<Throwable> wildcardErrors = new LinkedBlockingQueue<>();
        StompSession session3 = connectWithToken(outsiderToken, wildcardErrors);
        session3.subscribe("/topic/all", new NoOpFrameHandler());
        assertThat(wildcardErrors.poll(5, TimeUnit.SECONDS)).isNotNull();

        // Flush initial workspace creation events before subscribing
        outboxPublisher.publishPendingBatch();
        Thread.sleep(200);

        // Valid member subscription to own workspace succeeds and receives no cross-workspace events
        StompSession validOutsiderSession = connectWithToken(outsiderToken);
        BlockingQueue<WorkspaceWebSocketEvent> outsiderReceived = new LinkedBlockingQueue<>();
        validOutsiderSession.subscribe(
                "/topic/workspaces/" + outsiderWs.id() + "/events",
                new EventQueueFrameHandler(outsiderReceived)
        );
        Thread.sleep(200);

        // Create a project in Admin's workspace -> Outsider must NOT receive it
        projectService.createProject(
                adminWs.id(), admin.getId(), new CreateProjectRequest("Secret Proj", "SEC", "Desc"));
        outboxPublisher.publishPendingBatch();
        WorkspaceWebSocketEvent leaked = outsiderReceived.poll(800, TimeUnit.MILLISECONDS);
        assertThat(leaked).isNull();
        validOutsiderSession.disconnect();
    }

    @Test
    void rabbitMqBridgeDeliversWorkspaceEventsWorkspaceDeletionDuplicateIdAndDlqOnMalformed() throws Exception {
        User admin = createUser("WS Admin", ADMIN_EMAIL, true);
        String adminToken = issueJwt(admin.getId(), Instant.now().plusSeconds(300));

        WorkspaceResponse ws = workspaceService.createWorkspace(
                admin.getId(), new CreateWorkspaceRequest("Bridge WS", "ws-bridge"));
        ProjectResponse project = projectService.createProject(
                ws.id(), admin.getId(), new CreateProjectRequest("Bridge Proj", "BRG", "Desc"));
        outboxPublisher.publishPendingBatch();
        Thread.sleep(300);

        StompSession session = connectWithToken(adminToken);
        BlockingQueue<WorkspaceWebSocketEvent> received = new LinkedBlockingQueue<>();
        session.subscribe("/topic/workspaces/" + ws.id() + "/events", new EventQueueFrameHandler(received));
        Thread.sleep(200);

        // 1. Issue creation flows: PostgreSQL -> Outbox -> RabbitMQ -> Bridge -> STOMP WebSocket
        var issue = issueService.createIssue(
                ws.id(), project.id(), admin.getId(),
                new CreateIssueRequest("Realtime Issue", "Desc", IssueType.TASK, IssuePriority.HIGH, null, null, null)
        );
        outboxPublisher.publishPendingBatch();

        WorkspaceWebSocketEvent issueEvent = received.poll(5, TimeUnit.SECONDS);
        assertThat(issueEvent).isNotNull();
        assertThat(issueEvent.eventType()).isEqualTo(DomainEventTypes.ISSUE_CREATED);
        assertThat(issueEvent.aggregateId()).isEqualTo(issue.id());
        assertThat(issueEvent.workspaceId()).isEqualTo(ws.id());
        assertThat(issueEvent.eventId()).isNotNull();
        assertThat(issueEvent.payload()).containsEntry("issueKey", "BRG-1");

        // 2. Duplicate delivery preserves identical eventId
        OutboxEvent storedIssueEvent = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(DomainEventTypes.AGGREGATE_ISSUE, issue.id())
                .get(0);
        outboxPublisher.publishSingleEvent(storedIssueEvent, outboxProperties.getExchange());

        WorkspaceWebSocketEvent duplicateEvent = received.poll(5, TimeUnit.SECONDS);
        assertThat(duplicateEvent).isNotNull();
        assertThat(duplicateEvent.eventId()).isEqualTo(issueEvent.eventId());

        // 3. Workspace deletion event is routed using captured payload even after workspace row is deleted
        workspaceService.deleteWorkspace(ws.id(), admin.getId());
        outboxPublisher.publishPendingBatch();

        WorkspaceWebSocketEvent deletedEvent = received.poll(5, TimeUnit.SECONDS);
        assertThat(deletedEvent).isNotNull();
        assertThat(deletedEvent.eventType()).isEqualTo(DomainEventTypes.WORKSPACE_DELETED);
        assertThat(deletedEvent.workspaceId()).isEqualTo(ws.id());
        assertThat(deletedEvent.aggregateId()).isEqualTo(ws.id());

        session.disconnect();

        // 4. Unsupported/malformed event is rejected to Dead Letter Queue (DLQ) without infinite retry
        DomainEventEnvelope unsupported = new DomainEventEnvelope(
                UUID.randomUUID(),
                "UNKNOWN_UNSUPPORTED_EVENT",
                1,
                "unknown",
                UUID.randomUUID(),
                Instant.now(),
                Map.of("info", "bad")
        );
        rabbitTemplate.convertAndSend(outboxProperties.getExchange(), "devpulse.unknown.UNKNOWN", unsupported);

        Message dlqMessage = rabbitTemplate.receive(outboxProperties.getDeadLetterQueue(), 5000);
        assertThat(dlqMessage).isNotNull();
    }

    private User createUser(String fullName, String email, boolean active) {
        User user = new User(fullName, email, passwordEncoder.encode("StrongPassword123"));
        user.setActive(active);
        return userRepository.saveAndFlush(user);
    }

    private String issueJwt(UUID userId, Instant expiresAt) {
        Instant issuedAt = expiresAt.minusSeconds(300);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("devpulse-backend")
                .subject(userId.toString())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim("email", "ws@devpulse.local")
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private StompSession connectWithToken(String token) throws Exception {
        return connectWithToken(token, new LinkedBlockingQueue<>());
    }

    private StompSession connectWithToken(String token, BlockingQueue<Throwable> errorSink) throws Exception {
        WebSocketHttpHeaders handshakeHeaders = new WebSocketHttpHeaders();
        handshakeHeaders.add("Origin", "http://localhost:5173");

        StompHeaders connectHeaders = new StompHeaders();
        if (token != null) {
            connectHeaders.add("Authorization", "Bearer " + token);
        }

        String url = "ws://localhost:" + port + "/ws";
        return stompClient.connectAsync(url, handshakeHeaders, connectHeaders, new StompSessionHandlerAdapter() {
            @Override
            public void handleException(
                    StompSession session, StompCommand command, StompHeaders headers, byte[] payload, Throwable ex) {
                errorSink.offer(ex);
            }

            @Override
            public void handleTransportError(StompSession session, Throwable ex) {
                errorSink.offer(ex);
            }
        }).get(5, TimeUnit.SECONDS);
    }

    private static class NoOpFrameHandler implements StompFrameHandler {
        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
        }
    }

    private static class EventQueueFrameHandler implements StompFrameHandler {
        private final BlockingQueue<WorkspaceWebSocketEvent> queue;

        EventQueueFrameHandler(BlockingQueue<WorkspaceWebSocketEvent> queue) {
            this.queue = queue;
        }

        @Override
        public Type getPayloadType(StompHeaders headers) {
            return WorkspaceWebSocketEvent.class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            if (payload instanceof WorkspaceWebSocketEvent event) {
                queue.offer(event);
            }
        }
    }
}
