package com.devpulse.backend.websocket.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.devpulse.backend.defect.entity.Defect;
import com.devpulse.backend.defect.entity.DefectAttachment;
import com.devpulse.backend.defect.entity.DefectComment;
import com.devpulse.backend.defect.repository.DefectAttachmentRepository;
import com.devpulse.backend.defect.repository.DefectCommentRepository;
import com.devpulse.backend.defect.repository.DefectRepository;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.comment.repository.IssueCommentRepository;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.outbox.dto.DomainEventEnvelope;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.sprint.repository.SprintRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

class WorkspaceRoutingResolverTest {

    private DefectRepository defectRepository;
    private DefectCommentRepository defectCommentRepository;
    private DefectAttachmentRepository defectAttachmentRepository;
    private WorkspaceRoutingResolver resolver;

    private static final UUID WORKSPACE_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_WORKSPACE_ID = UUID.fromString("99999999-9999-9999-9999-999999999999");

    @BeforeEach
    void setUp() {
        defectRepository = mock(DefectRepository.class);
        defectCommentRepository = mock(DefectCommentRepository.class);
        defectAttachmentRepository = mock(DefectAttachmentRepository.class);
        resolver = new WorkspaceRoutingResolver(
                mock(ProjectRepository.class),
                mock(IssueRepository.class),
                mock(SprintRepository.class),
                mock(IssueCommentRepository.class),
                mock(IssueAttachmentRepository.class),
                defectRepository,
                defectCommentRepository,
                defectAttachmentRepository
        );
    }

    private DomainEventEnvelope envelope(String aggregateType, UUID aggregateId, String eventType, Map<String, Object> payload) {
        return new DomainEventEnvelope(
                UUID.randomUUID(),
                eventType,
                1,
                aggregateType,
                aggregateId,
                Instant.now(),
                payload
        );
    }

    private Defect mockDefectWithWorkspace(UUID wsId) {
        Workspace ws = mock(Workspace.class);
        when(ws.getId()).thenReturn(wsId);
        Defect defect = mock(Defect.class);
        when(defect.getWorkspace()).thenReturn(ws);
        return defect;
    }

    @Test
    void resolvesAllDefectAggregateEventTypesFromTrustedDatabaseRelationship() {
        UUID defectId = UUID.randomUUID();
        Defect defect = mockDefectWithWorkspace(WORKSPACE_ID);
        when(defectRepository.findById(defectId)).thenReturn(Optional.of(defect));

        List<String> defectEvents = List.of(
                DomainEventTypes.DEFECT_CREATED,
                DomainEventTypes.DEFECT_UPDATED,
                DomainEventTypes.DEFECT_STATUS_CHANGED,
                DomainEventTypes.DEFECT_ASSIGNEE_CHANGED,
                DomainEventTypes.DEFECT_QA_OWNER_CHANGED,
                DomainEventTypes.DEFECT_DUPLICATED,
                DomainEventTypes.DEFECT_ARCHIVED,
                DomainEventTypes.DEFECT_RESTORED
        );

        // Even if payload carries a spoofed workspaceId, trusted DB relationship MUST win
        Map<String, Object> spoofedPayload = Map.of("workspaceId", OTHER_WORKSPACE_ID.toString());
        for (String eventType : defectEvents) {
            UUID resolved = resolver.resolveWorkspaceId(
                    envelope(DomainEventTypes.AGGREGATE_DEFECT, defectId, eventType, spoofedPayload)
            );
            assertEquals(WORKSPACE_ID, resolved, "Expected trusted workspaceId for " + eventType);
        }
    }

    @Test
    void resolvesDefectCommentAndAttachmentEventsFromTrustedDatabaseRelationships() {
        UUID commentId = UUID.randomUUID();
        UUID attachmentId = UUID.randomUUID();
        Defect defect = mockDefectWithWorkspace(WORKSPACE_ID);

        DefectComment comment = mock(DefectComment.class);
        when(comment.getDefect()).thenReturn(defect);
        when(defectCommentRepository.findById(commentId)).thenReturn(Optional.of(comment));

        DefectAttachment attachment = mock(DefectAttachment.class);
        when(attachment.getDefect()).thenReturn(defect);
        when(defectAttachmentRepository.findById(attachmentId)).thenReturn(Optional.of(attachment));

        assertEquals(
                WORKSPACE_ID,
                resolver.resolveWorkspaceId(envelope(
                        DomainEventTypes.AGGREGATE_DEFECT_COMMENT,
                        commentId,
                        DomainEventTypes.DEFECT_COMMENT_CREATED,
                        Map.of("workspaceId", OTHER_WORKSPACE_ID.toString())
                ))
        );
        assertEquals(
                WORKSPACE_ID,
                resolver.resolveWorkspaceId(envelope(
                        DomainEventTypes.AGGREGATE_DEFECT_ATTACHMENT,
                        attachmentId,
                        DomainEventTypes.DEFECT_ATTACHMENT_ADDED,
                        Map.of("workspaceId", OTHER_WORKSPACE_ID.toString())
                ))
        );
        assertEquals(
                WORKSPACE_ID,
                resolver.resolveWorkspaceId(envelope(
                        DomainEventTypes.AGGREGATE_DEFECT_ATTACHMENT,
                        attachmentId,
                        DomainEventTypes.DEFECT_ATTACHMENT_DELETED,
                        Map.of("workspaceId", OTHER_WORKSPACE_ID.toString())
                ))
        );
    }

    @Test
    void fallsBackToPayloadWorkspaceIdWhenEntityIsAbsent() {
        UUID defectId = UUID.randomUUID();
        UUID commentId = UUID.randomUUID();
        UUID attachmentId = UUID.randomUUID();

        when(defectRepository.findById(defectId)).thenReturn(Optional.empty());
        when(defectCommentRepository.findById(commentId)).thenReturn(Optional.empty());
        when(defectAttachmentRepository.findById(attachmentId)).thenReturn(Optional.empty());

        Map<String, Object> payload = Map.of("workspaceId", WORKSPACE_ID.toString());

        assertEquals(WORKSPACE_ID, resolver.resolveWorkspaceId(
                envelope(DomainEventTypes.AGGREGATE_DEFECT, defectId, DomainEventTypes.DEFECT_ARCHIVED, payload)
        ));
        assertEquals(WORKSPACE_ID, resolver.resolveWorkspaceId(
                envelope(DomainEventTypes.AGGREGATE_DEFECT_COMMENT, commentId, DomainEventTypes.DEFECT_COMMENT_CREATED, payload)
        ));
        assertEquals(WORKSPACE_ID, resolver.resolveWorkspaceId(
                envelope(DomainEventTypes.AGGREGATE_DEFECT_ATTACHMENT, attachmentId, DomainEventTypes.DEFECT_ATTACHMENT_DELETED, payload)
        ));
    }

    @Test
    void rejectsMalformedUnsupportedAndUnresolvedEvents() {
        UUID missingId = UUID.randomUUID();
        when(defectRepository.findById(missingId)).thenReturn(Optional.empty());

        // Malformed null envelope
        assertThrows(AmqpRejectAndDontRequeueException.class, () -> resolver.resolveWorkspaceId(null));

        // Unsupported event type
        assertThrows(
                AmqpRejectAndDontRequeueException.class,
                () -> resolver.resolveWorkspaceId(envelope(
                        DomainEventTypes.AGGREGATE_DEFECT,
                        missingId,
                        "DEFECT_UNKNOWN_EVENT",
                        Map.of("workspaceId", WORKSPACE_ID.toString())
                ))
        );

        // Missing payload workspaceId when entity absent
        assertThrows(
                AmqpRejectAndDontRequeueException.class,
                () -> resolver.resolveWorkspaceId(envelope(
                        DomainEventTypes.AGGREGATE_DEFECT,
                        missingId,
                        DomainEventTypes.DEFECT_CREATED,
                        Map.of()
                ))
        );

        // Invalid UUID in payload workspaceId when entity absent
        assertThrows(
                AmqpRejectAndDontRequeueException.class,
                () -> resolver.resolveWorkspaceId(envelope(
                        DomainEventTypes.AGGREGATE_DEFECT,
                        missingId,
                        DomainEventTypes.DEFECT_CREATED,
                        Map.of("workspaceId", "not-a-uuid")
                ))
        );
    }
}
