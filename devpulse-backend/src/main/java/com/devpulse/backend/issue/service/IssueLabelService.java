package com.devpulse.backend.issue.service;

import com.devpulse.backend.issue.dto.CreateIssueLabelRequest;
import com.devpulse.backend.issue.dto.IssueLabelResponse;
import com.devpulse.backend.issue.dto.UpdateIssueLabelRequest;
import com.devpulse.backend.issue.entity.IssueLabel;
import com.devpulse.backend.issue.repository.IssueLabelRepository;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service implementing workspace-scoped issue label management and RBAC.
 */
@Service
public class IssueLabelService {

    private final IssueLabelRepository issueLabelRepository;
    private final WorkspaceAuthorizationService authorizationService;

    public IssueLabelService(
            IssueLabelRepository issueLabelRepository,
            WorkspaceAuthorizationService authorizationService
    ) {
        this.issueLabelRepository = issueLabelRepository;
        this.authorizationService = authorizationService;
    }

    @Transactional
    public IssueLabelResponse createLabel(UUID workspaceId, UUID actorUserId, CreateIssueLabelRequest request) {
        WorkspaceMember membership = authorizationService.requireRole(
                workspaceId,
                actorUserId,
                WorkspaceRole.ADMIN,
                WorkspaceRole.MAINTAINER
        );

        String trimmedName = request.name().trim();
        if (issueLabelRepository.existsByWorkspaceIdAndNameIgnoreCase(workspaceId, trimmedName)) {
            throw new DuplicateIssueLabelException("A label with this name already exists in the workspace");
        }

        IssueLabel label = new IssueLabel(membership.getWorkspace(), trimmedName, request.color());
        try {
            IssueLabel saved = issueLabelRepository.saveAndFlush(label);
            return toResponse(saved, workspaceId);
        } catch (DataIntegrityViolationException ex) {
            throw new DuplicateIssueLabelException("A label with this name already exists in the workspace");
        }
    }

    @Transactional(readOnly = true)
    public List<IssueLabelResponse> listLabels(UUID workspaceId, UUID actorUserId) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        return issueLabelRepository.findByWorkspaceIdOrderByNameAsc(workspaceId).stream()
                .map(label -> toResponse(label, workspaceId))
                .toList();
    }

    @Transactional
    public IssueLabelResponse updateLabel(
            UUID workspaceId,
            UUID labelId,
            UUID actorUserId,
            UpdateIssueLabelRequest request
    ) {
        authorizationService.requireRole(
                workspaceId,
                actorUserId,
                WorkspaceRole.ADMIN,
                WorkspaceRole.MAINTAINER
        );

        IssueLabel label = issueLabelRepository.findByIdAndWorkspaceId(labelId, workspaceId)
                .orElseThrow(() -> new IssueLabelNotFoundException("Label not found"));

        if (request.name() != null) {
            String trimmedName = request.name().trim();
            if (trimmedName.isEmpty()) {
                throw new IllegalArgumentException("Label name must not be blank");
            }
            if (issueLabelRepository.existsByWorkspaceIdAndNameIgnoreCaseAndIdNot(workspaceId, trimmedName, labelId)) {
                throw new DuplicateIssueLabelException("A label with this name already exists in the workspace");
            }
            label.setName(trimmedName);
        }

        if (request.color() != null) {
            label.setColor(request.color());
        }

        try {
            IssueLabel saved = issueLabelRepository.saveAndFlush(label);
            return toResponse(saved, workspaceId);
        } catch (DataIntegrityViolationException ex) {
            throw new DuplicateIssueLabelException("A label with this name already exists in the workspace");
        }
    }

    @Transactional
    public void deleteLabel(UUID workspaceId, UUID labelId, UUID actorUserId) {
        authorizationService.requireRole(
                workspaceId,
                actorUserId,
                WorkspaceRole.ADMIN,
                WorkspaceRole.MAINTAINER
        );

        IssueLabel label = issueLabelRepository.findByIdAndWorkspaceId(labelId, workspaceId)
                .orElseThrow(() -> new IssueLabelNotFoundException("Label not found"));

        issueLabelRepository.delete(label);
    }

    public static IssueLabelResponse toResponse(IssueLabel label, UUID workspaceId) {
        return new IssueLabelResponse(
                label.getId(),
                workspaceId,
                label.getName(),
                label.getColor(),
                label.getCreatedAt()
        );
    }
}
