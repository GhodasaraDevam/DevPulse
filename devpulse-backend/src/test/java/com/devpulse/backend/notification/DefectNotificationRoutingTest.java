package com.devpulse.backend.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.devpulse.backend.defect.entity.Defect;
import com.devpulse.backend.defect.entity.DefectEnvironment;
import com.devpulse.backend.defect.entity.DefectPriority;
import com.devpulse.backend.defect.entity.DefectSeverity;
import com.devpulse.backend.defect.repository.DefectRepository;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.notification.entity.Notification;
import com.devpulse.backend.notification.entity.NotificationType;
import com.devpulse.backend.notification.repository.NotificationRepository;
import com.devpulse.backend.notification.service.NotificationService;
import com.devpulse.backend.outbox.dto.DomainEventEnvelope;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class DefectNotificationRoutingTest {

    private NotificationRepository notificationRepository;
    private WorkspaceRepository workspaceRepository;
    private WorkspaceMemberRepository memberRepository;
    private DefectRepository defectRepository;
    private SimpMessagingTemplate messagingTemplate;
    private NotificationService service;

    private UUID wsId;
    private UUID defectId;
    private Workspace workspace;
    private Project project;
    private User qaOwner;
    private User qaLead1;
    private User qaLead2;
    private User inactiveLead;
    private User dev;

    @BeforeEach
    void setUp() throws Exception {
        notificationRepository = mock(NotificationRepository.class);
        workspaceRepository = mock(WorkspaceRepository.class);
        memberRepository = mock(WorkspaceMemberRepository.class);
        IssueRepository issueRepository = mock(IssueRepository.class);
        defectRepository = mock(DefectRepository.class);
        messagingTemplate = mock(SimpMessagingTemplate.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(notificationRepository.saveAndFlush(any(Notification.class))).thenAnswer(inv -> inv.getArgument(0));

        service = new NotificationService(
                notificationRepository, workspaceRepository, memberRepository,
                issueRepository, defectRepository, messagingTemplate, txManager
        );

        wsId = UUID.randomUUID();
        defectId = UUID.randomUUID();
        qaOwner = makeUser("QA Owner", "owner@t.local", true);
        qaLead1 = makeUser("QA Lead 1", "lead1@t.local", true);
        qaLead2 = makeUser("QA Lead 2", "lead2@t.local", true);
        inactiveLead = makeUser("Inactive Lead", "inact@t.local", false);
        dev = makeUser("Dev", "dev@t.local", true);

        workspace = new Workspace("WS", "ws", null, qaLead1);
        setId(workspace, wsId);
        project = new Project(workspace, "Proj", "PRJ", null, ProjectStatus.ACTIVE, qaLead1);
        when(workspaceRepository.findById(wsId)).thenReturn(Optional.of(workspace));
    }

    @Test
    void notifiesAssignedActiveQaOwnerFirstWithoutPagingQaLeads() throws Exception {
        Defect defect = makeDefect(qaOwner, dev);
        when(defectRepository.findByIdAndWorkspaceId(defectId, wsId)).thenReturn(Optional.of(defect));
        when(memberRepository.findByIdWorkspaceIdAndIdUserId(wsId, qaOwner.getId()))
                .thenReturn(Optional.of(member(qaOwner, QaRole.QA)));

        service.processDomainEvent(statusEvent("RESOLVED", dev.getId()));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(1)).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getRecipient().getId()).isEqualTo(qaOwner.getId());
        assertThat(captor.getValue().getNotificationType()).isEqualTo(NotificationType.DEFECT_RESOLVED);
        verify(memberRepository, never()).findByIdWorkspaceIdAndQaRoleIn(any(), any());
    }

    @Test
    void fallsBackToActiveDeduplicatedQaLeadsWhenNoEligibleQaOwner() throws Exception {
        Defect defect = makeDefect(null, dev);
        when(defectRepository.findByIdAndWorkspaceId(defectId, wsId)).thenReturn(Optional.of(defect));
        when(memberRepository.findByIdWorkspaceIdAndQaRoleIn(wsId, List.of(QaRole.QA_LEAD)))
                .thenReturn(List.of(
                        member(qaLead1, QaRole.QA_LEAD),
                        member(qaLead1, QaRole.QA_LEAD), // duplicate
                        member(qaLead2, QaRole.QA_LEAD),
                        member(inactiveLead, QaRole.QA_LEAD) // inactive
                ));

        service.processDomainEvent(statusEvent("PENDING_QA_REVIEW", dev.getId()));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(2)).saveAndFlush(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(n -> n.getRecipient().getId())
                .containsExactlyInAnyOrder(qaLead1.getId(), qaLead2.getId());
        assertThat(captor.getAllValues())
                .allMatch(n -> n.getNotificationType() == NotificationType.DEFECT_REVIEW_REQUESTED);
    }

    @Test
    void retryWithSameEventIdDoesNotDuplicateNotification() throws Exception {
        Defect defect = makeDefect(qaOwner, dev);
        DomainEventEnvelope envelope = statusEvent("RESOLVED", dev.getId());
        when(defectRepository.findByIdAndWorkspaceId(defectId, wsId)).thenReturn(Optional.of(defect));
        when(memberRepository.findByIdWorkspaceIdAndIdUserId(wsId, qaOwner.getId()))
                .thenReturn(Optional.of(member(qaOwner, QaRole.QA)));
        when(notificationRepository.existsByRecipientIdAndEventId(qaOwner.getId(), envelope.eventId()))
                .thenReturn(true);

        service.processDomainEvent(envelope);

        verify(notificationRepository, never()).saveAndFlush(any());
        verify(messagingTemplate, never()).convertAndSendToUser(any(), any(), any());
    }

    @Test
    void internalQaCommentNeverNotifiesDeveloper() throws Exception {
        Defect defect = makeDefect(qaOwner, dev);
        when(defectRepository.findByIdAndWorkspaceId(defectId, wsId)).thenReturn(Optional.of(defect));
        when(memberRepository.findByIdWorkspaceIdAndIdUserId(wsId, qaOwner.getId()))
                .thenReturn(Optional.of(member(qaOwner, QaRole.QA)));

        DomainEventEnvelope event = new DomainEventEnvelope(
                UUID.randomUUID(),
                DomainEventTypes.DEFECT_COMMENT_CREATED,
                1,
                DomainEventTypes.AGGREGATE_DEFECT_COMMENT,
                UUID.randomUUID(),
                Instant.now(),
                Map.of(
                        "workspaceId", wsId.toString(),
                        "defectId", defectId.toString(),
                        "authorId", qaLead1.getId().toString(),
                        "internal", true
                ),
                1L
        );

        service.processDomainEvent(event);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(1)).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getRecipient().getId()).isEqualTo(qaOwner.getId());
    }

    private DomainEventEnvelope statusEvent(String toStatus, UUID actorId) {
        return new DomainEventEnvelope(
                UUID.randomUUID(),
                DomainEventTypes.DEFECT_STATUS_CHANGED,
                1,
                DomainEventTypes.AGGREGATE_DEFECT,
                defectId,
                Instant.now(),
                Map.of(
                        "workspaceId", wsId.toString(),
                        "defectId", defectId.toString(),
                        "defectKey", "PRJ-DEF-1",
                        "toStatus", toStatus,
                        "changedByUserId", actorId.toString()
                ),
                2L
        );
    }

    private Defect makeDefect(User owner, User assignee) throws Exception {
        Defect d = new Defect(
                workspace, project, "PRJ-DEF-1", "Bug", null, "Auth",
                DefectEnvironment.QA, null, "1.0.0", "Steps", "Exp", "Act",
                DefectSeverity.MAJOR, DefectPriority.HIGH, qaLead1, qaLead1.getFullName(),
                assignee, owner, null, null
        );
        setId(d, defectId);
        return d;
    }

    private WorkspaceMember member(User user, QaRole qaRole) {
        WorkspaceMember m = new WorkspaceMember(workspace, user, WorkspaceRole.MEMBER);
        m.setQaRole(qaRole);
        return m;
    }

    private User makeUser(String name, String email, boolean active) throws Exception {
        User u = new User(name, email, "hash");
        setId(u, UUID.randomUUID());
        u.setActive(active);
        return u;
    }

    private static void setId(Object entity, UUID id) throws Exception {
        Field f = entity.getClass().getDeclaredField("id");
        f.setAccessible(true);
        f.set(entity, id);
    }
}
