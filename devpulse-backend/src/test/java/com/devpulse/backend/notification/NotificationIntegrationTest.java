package com.devpulse.backend.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.auth.entity.RefreshToken;
import com.devpulse.backend.auth.repository.RefreshTokenRepository;
import com.devpulse.backend.issue.comment.dto.CreateIssueCommentRequest;
import com.devpulse.backend.issue.comment.service.IssueCommentService;
import com.devpulse.backend.issue.dto.CreateIssueRequest;
import com.devpulse.backend.issue.dto.IssueResponse;
import com.devpulse.backend.issue.dto.UpdateIssueRequest;
import com.devpulse.backend.issue.dto.UpdateIssueStatusRequest;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.service.IssueService;
import com.devpulse.backend.notification.config.NotificationProperties;
import com.devpulse.backend.notification.dto.NotificationResponse;
import com.devpulse.backend.notification.entity.Notification;
import com.devpulse.backend.notification.entity.NotificationType;
import com.devpulse.backend.notification.repository.NotificationRepository;
import com.devpulse.backend.notification.service.NotificationService;
import com.devpulse.backend.outbox.config.OutboxProperties;
import com.devpulse.backend.outbox.dto.DomainEventEnvelope;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.entity.OutboxEvent;
import com.devpulse.backend.outbox.publisher.OutboxPublisher;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import com.devpulse.backend.project.dto.CreateProjectRequest;
import com.devpulse.backend.project.dto.ProjectResponse;
import com.devpulse.backend.project.service.ProjectService;
import com.devpulse.backend.sprint.dto.CreateSprintRequest;
import com.devpulse.backend.sprint.dto.SprintResponse;
import com.devpulse.backend.sprint.service.SprintService;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.dto.AddWorkspaceMemberRequest;
import com.devpulse.backend.workspace.dto.CreateWorkspaceRequest;
import com.devpulse.backend.workspace.dto.WorkspaceResponse;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import com.devpulse.backend.workspace.service.WorkspaceService;
import java.lang.reflect.Type;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.outbox.enabled=false",
                "app.websocket.bridge-enabled=false",
                "app.notification.consumer-enabled=true",
                "app.outbox.exchange=devpulse.test.notif.events",
                "app.outbox.queue=devpulse.test.notif.queue",
                "app.outbox.dead-letter-exchange=devpulse.test.notif.dlx",
                "app.outbox.dead-letter-queue=devpulse.test.notif.dlq",
                "app.notification.queue=devpulse.test.notif.notifications.queue"
        }
)
@ActiveProfiles("dev")
class NotificationIntegrationTest {

    private static final String ADMIN_EMAIL = "notif.admin@devpulse.local";
    private static final String MAINTAINER_EMAIL = "notif.maint@devpulse.local";
    private static final String MEMBER_EMAIL = "notif.member@devpulse.local";
    private static final String INACTIVE_EMAIL = "notif.inactive@devpulse.local";
    private static final String PASSWORD = "StrongPassword123";

    private static final List<String> TEST_EMAILS = List.of(
            ADMIN_EMAIL,
            MAINTAINER_EMAIL,
            MEMBER_EMAIL,
            INACTIVE_EMAIL
    );

    @LocalServerPort
    private int port;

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

    @MockitoSpyBean
    private NotificationRepository notificationRepository;

    @MockitoSpyBean
    private SimpMessagingTemplate messagingTemplate;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private WorkspaceService workspaceService;

    @Autowired
    private ProjectService projectService;

    @Autowired
    private IssueService issueService;

    @Autowired
    private IssueCommentService commentService;

    @Autowired
    private SprintService sprintService;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private OutboxProperties outboxProperties;

    @Autowired
    private NotificationProperties notificationProperties;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    private MockMvc mockMvc;
    private WebSocketStompClient stompClient;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        stompClient = new WebSocketStompClient(new StandardWebSocketClient());
        stompClient.setMessageConverter(new JacksonJsonMessageConverter());
        reset(notificationRepository, messagingTemplate);
        cleanupTestData();
        purgeQueues();
    }

    @AfterEach
    void tearDown() {
        reset(notificationRepository, messagingTemplate);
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
            admin.purgeQueue(notificationProperties.getQueue(), true);
            admin.purgeQueue(outboxProperties.getDeadLetterQueue(), true);
        } catch (Exception ignored) {
        }
    }

    private void cleanupTestData() {
        outboxEventRepository.deleteAll();
        notificationRepository.deleteAll();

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
    void notificationRulesIdempotencyRestApiAndPrivateStompDelivery() throws Exception {
        String adminToken = registerAndGetToken("Notif Admin", ADMIN_EMAIL);
        String maintToken = registerAndGetToken("Notif Maintainer", MAINTAINER_EMAIL);
        String memberToken = registerAndGetToken("Notif Member", MEMBER_EMAIL);
        registerAndGetToken("Notif Inactive", INACTIVE_EMAIL);

        User admin = userRepository.findByEmailIgnoreCase(ADMIN_EMAIL).orElseThrow();
        User maintainer = userRepository.findByEmailIgnoreCase(MAINTAINER_EMAIL).orElseThrow();
        User member = userRepository.findByEmailIgnoreCase(MEMBER_EMAIL).orElseThrow();
        User inactive = userRepository.findByEmailIgnoreCase(INACTIVE_EMAIL).orElseThrow();

        WorkspaceResponse ws = workspaceService.createWorkspace(
                admin.getId(), new CreateWorkspaceRequest("Notif WS", "notif-ws"));
        workspaceService.addMember(ws.id(), admin.getId(), new AddWorkspaceMemberRequest(MAINTAINER_EMAIL, WorkspaceRole.MAINTAINER));
        workspaceService.addMember(ws.id(), admin.getId(), new AddWorkspaceMemberRequest(MEMBER_EMAIL, WorkspaceRole.MEMBER));
        workspaceService.addMember(ws.id(), admin.getId(), new AddWorkspaceMemberRequest(INACTIVE_EMAIL, WorkspaceRole.MAINTAINER));

        inactive.setActive(false);
        userRepository.saveAndFlush(inactive);

        ProjectResponse project = projectService.createProject(
                ws.id(), admin.getId(), new CreateProjectRequest("Notif Project", "NTF", "Desc"));

        // Connect member & maintainer to private /user/queue/notifications
        StompSession memberSession = connectWithToken(memberToken);
        BlockingQueue<NotificationResponse> memberWsQueue = new LinkedBlockingQueue<>();
        memberSession.subscribe("/user/queue/notifications", new NotificationFrameHandler(memberWsQueue));

        StompSession maintSession = connectWithToken(maintToken);
        BlockingQueue<NotificationResponse> maintWsQueue = new LinkedBlockingQueue<>();
        maintSession.subscribe("/user/queue/notifications", new NotificationFrameHandler(maintWsQueue));
        Thread.sleep(200);

        // 1. ISSUE_CREATED with assignee -> notifies member via RabbitMQ + STOMP
        IssueResponse issue = issueService.createIssue(
                ws.id(), project.id(), admin.getId(),
                new CreateIssueRequest("Assigned at creation", "Desc", IssueType.TASK, IssuePriority.HIGH, member.getId(), null, null)
        );
        outboxPublisher.publishPendingBatch();

        NotificationResponse createdNotif = memberWsQueue.poll(5, TimeUnit.SECONDS);
        assertThat(createdNotif).isNotNull();
        assertThat(createdNotif.notificationType()).isEqualTo(NotificationType.ISSUE_ASSIGNED);
        assertThat(createdNotif.resourceId()).isEqualTo(issue.id());
        // Maintainer must NOT receive Member's private notification
        assertThat(maintWsQueue.poll(300, TimeUnit.MILLISECONDS)).isNull();

        // 2. ISSUE_ASSIGNEE_CHANGED: self-assignment by maintainer -> NO notification; assigning member -> notifies member
        issueService.updateIssue(ws.id(), project.id(), issue.id(), maintainer.getId(),
                new UpdateIssueRequest(null, null, null, null, maintainer.getId(), null, null));
        outboxPublisher.publishPendingBatch();
        assertThat(maintWsQueue.poll(400, TimeUnit.MILLISECONDS)).isNull();

        issueService.updateIssue(ws.id(), project.id(), issue.id(), admin.getId(),
                new UpdateIssueRequest(null, null, null, null, member.getId(), null, null));
        outboxPublisher.publishPendingBatch();
        NotificationResponse reassignedNotif = memberWsQueue.poll(5, TimeUnit.SECONDS);
        assertThat(reassignedNotif).isNotNull();
        assertThat(reassignedNotif.notificationType()).isEqualTo(NotificationType.ISSUE_ASSIGNED);

        // 3. ISSUE_COMMENT_CREATED: maintainer comments -> notifies reporter (admin) and assignee (member), excludes maintainer
        commentService.createComment(ws.id(), project.id(), issue.id(), maintainer.getId(),
                new CreateIssueCommentRequest("Please check this"));
        outboxPublisher.publishPendingBatch();
        NotificationResponse commentNotifForMember = memberWsQueue.poll(5, TimeUnit.SECONDS);
        assertThat(commentNotifForMember).isNotNull();
        assertThat(commentNotifForMember.notificationType()).isEqualTo(NotificationType.ISSUE_COMMENTED);
        assertThat(maintWsQueue.poll(300, TimeUnit.MILLISECONDS)).isNull();

        // Deduplicate if reporter == assignee: admin creates issue assigned to admin, member comments -> 1 notification for admin
        IssueResponse selfIssue = issueService.createIssue(
                ws.id(), project.id(), admin.getId(),
                new CreateIssueRequest("Self issue", "Desc", IssueType.BUG, IssuePriority.MEDIUM, admin.getId(), null, null)
        );
        commentService.createComment(ws.id(), project.id(), selfIssue.id(), member.getId(),
                new CreateIssueCommentRequest("Comment on self issue"));
        outboxPublisher.publishPendingBatch();
        Thread.sleep(400);
        long adminCommentNotifs = notificationRepository.findByRecipientId(admin.getId(),
                        org.springframework.data.domain.PageRequest.of(0, 50)).getContent().stream()
                .filter(n -> n.getNotificationType() == NotificationType.ISSUE_COMMENTED
                        && selfIssue.id().equals(n.getResourceId()))
                .count();
        assertThat(adminCommentNotifs).isEqualTo(1);

        // 4. SPRINT_STARTED & SPRINT_COMPLETED -> notifies active ADMIN & MAINTAINER only (not MEMBER, not inactive)
        SprintResponse sprint = sprintService.createSprint(ws.id(), project.id(), admin.getId(),
                new CreateSprintRequest("Sprint 1", "Goal", LocalDate.now(), LocalDate.now().plusDays(14)));
        sprintService.startSprint(ws.id(), project.id(), sprint.id(), admin.getId());
        outboxPublisher.publishPendingBatch();

        NotificationResponse sprintStartedForMaint = maintWsQueue.poll(5, TimeUnit.SECONDS);
        assertThat(sprintStartedForMaint).isNotNull();
        assertThat(sprintStartedForMaint.notificationType()).isEqualTo(NotificationType.SPRINT_STARTED);
        assertThat(memberWsQueue.poll(300, TimeUnit.MILLISECONDS)).isNull();
        assertThat(notificationRepository.countByRecipientIdAndReadFalse(inactive.getId())).isZero();

        // 5. Noisy/unsupported events (STATUS_CHANGED) create NO notification
        long memberCountBeforeStatus = notificationRepository.countByRecipientIdAndReadFalse(member.getId());
        issueService.updateIssueStatus(ws.id(), project.id(), issue.id(), admin.getId(),
                new UpdateIssueStatusRequest(IssueStatus.TODO));
        outboxPublisher.publishPendingBatch();
        Thread.sleep(300);
        assertThat(notificationRepository.countByRecipientIdAndReadFalse(member.getId()))
                .isEqualTo(memberCountBeforeStatus);

        // 6. Idempotency: redelivering an outbox event does NOT create duplicate notifications
        OutboxEvent issueCreatedOutbox = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(DomainEventTypes.AGGREGATE_ISSUE, issue.id())
                .get(0);
        outboxPublisher.publishSingleEvent(issueCreatedOutbox, outboxProperties.getExchange());
        Thread.sleep(400);
        assertThat(notificationRepository.countByRecipientIdAndReadFalse(member.getId()))
                .isEqualTo(memberCountBeforeStatus);

        // 7. REST API: list, unreadOnly, unread-count, mark-one-read (idempotent + 404 IDOR), mark-all-read
        mockMvc.perform(get("/api/v1/notifications/unread-count")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(3));

        mockMvc.perform(get("/api/v1/notifications")
                        .param("unreadOnly", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3));

        // Mark one as read (idempotent)
        mockMvc.perform(patch("/api/v1/notifications/" + createdNotif.id() + "/read")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isRead").value(true))
                .andExpect(jsonPath("$.readAt").isNotEmpty());

        mockMvc.perform(patch("/api/v1/notifications/" + createdNotif.id() + "/read")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isRead").value(true));

        // Cross-user notification ID returns 404 (IDOR prevention)
        mockMvc.perform(patch("/api/v1/notifications/" + createdNotif.id() + "/read")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + maintToken))
                .andExpect(status().isNotFound());

        // Mark all as read affects only member
        mockMvc.perform(patch("/api/v1/notifications/read-all")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/notifications/unread-count")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));

        assertThat(notificationRepository.countByRecipientIdAndReadFalse(admin.getId())).isGreaterThan(0);

        memberSession.disconnect();
        maintSession.disconnect();
    }

    @Test
    void resilienceWebSocketFailurePartialRollbackDbUniqueAndDlq() throws Exception {
        String adminToken = registerAndGetToken("Notif Admin", ADMIN_EMAIL);
        User admin = userRepository.findByEmailIgnoreCase(ADMIN_EMAIL).orElseThrow();
        WorkspaceResponse ws = workspaceService.createWorkspace(
                admin.getId(), new CreateWorkspaceRequest("Resilience WS", "notif-res-ws"));

        // 1. WebSocket send failure does NOT roll back persisted notification; user retrieves via REST
        doThrow(new RuntimeException("Simulated STOMP failure"))
                .when(messagingTemplate).convertAndSendToUser(anyString(), anyString(), any());

        UUID wsFailureEventId = UUID.randomUUID();
        notificationService.processDomainEvent(new DomainEventEnvelope(
                wsFailureEventId,
                DomainEventTypes.ISSUE_CREATED,
                1,
                DomainEventTypes.AGGREGATE_ISSUE,
                UUID.randomUUID(),
                Instant.now(),
                Map.of(
                        "workspaceId", ws.id().toString(),
                        "assigneeId", admin.getId().toString(),
                        "issueKey", "RES-1",
                        "title", "Offline resilient"
                )
        ));

        mockMvc.perform(get("/api/v1/notifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].title").value("New issue assigned to you"));

        reset(messagingTemplate);

        // 2. DB uniqueness constraint prevents duplicate (recipient_id, event_id)
        Notification duplicate = new Notification(
                admin,
                workspaceRepository.findById(ws.id()).orElseThrow(),
                wsFailureEventId,
                NotificationType.ISSUE_ASSIGNED,
                "Dup",
                "Dup",
                "ISSUE",
                UUID.randomUUID()
        );
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> notificationRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 3. Partial processing failure rolls back all notifications in the event transaction
        UUID rollbackEventId = UUID.randomUUID();
        doThrow(new RuntimeException("Simulated DB failure"))
                .when(notificationRepository).saveAndFlush(any(Notification.class));

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                notificationService.processDomainEvent(new DomainEventEnvelope(
                        rollbackEventId,
                        DomainEventTypes.ISSUE_CREATED,
                        1,
                        DomainEventTypes.AGGREGATE_ISSUE,
                        UUID.randomUUID(),
                        Instant.now(),
                        Map.of(
                                "workspaceId", ws.id().toString(),
                                "assigneeId", admin.getId().toString(),
                                "issueKey", "RES-2"
                        )
                ))
        ).isInstanceOf(RuntimeException.class);

        reset(notificationRepository);
        assertThat(notificationRepository.existsByRecipientIdAndEventId(admin.getId(), rollbackEventId)).isFalse();

        // 4. Malformed event published to RabbitMQ reaches DLQ
        DomainEventEnvelope malformed = new DomainEventEnvelope(
                null,
                DomainEventTypes.ISSUE_CREATED,
                1,
                DomainEventTypes.AGGREGATE_ISSUE,
                UUID.randomUUID(),
                Instant.now(),
                Map.of()
        );
        rabbitTemplate.convertAndSend(outboxProperties.getExchange(), "devpulse.issue.MALFORMED", malformed);
        Message dlqMsg = rabbitTemplate.receive(outboxProperties.getDeadLetterQueue(), 5000);
        assertThat(dlqMsg).isNotNull();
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

        Matcher matcher = Pattern.compile("\"accessToken\"\\s*:\\s*\"([^\"]+)\"")
                .matcher(result.getResponse().getContentAsString());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private StompSession connectWithToken(String token) throws Exception {
        WebSocketHttpHeaders handshakeHeaders = new WebSocketHttpHeaders();
        handshakeHeaders.add("Origin", "http://localhost:5173");

        StompHeaders connectHeaders = new StompHeaders();
        connectHeaders.add("Authorization", "Bearer " + token);

        String url = "ws://localhost:" + port + "/ws";
        return stompClient.connectAsync(url, handshakeHeaders, connectHeaders, new StompSessionHandlerAdapter() {
        }).get(5, TimeUnit.SECONDS);
    }

    private static class NotificationFrameHandler implements StompFrameHandler {
        private final BlockingQueue<NotificationResponse> queue;

        NotificationFrameHandler(BlockingQueue<NotificationResponse> queue) {
            this.queue = queue;
        }

        @Override
        public Type getPayloadType(StompHeaders headers) {
            return NotificationResponse.class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            if (payload instanceof NotificationResponse response) {
                queue.offer(response);
            }
        }
    }
}
