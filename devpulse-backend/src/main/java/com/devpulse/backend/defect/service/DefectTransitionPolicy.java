package com.devpulse.backend.defect.service;

import com.devpulse.backend.defect.dto.DefectTransitionRequest;
import com.devpulse.backend.defect.entity.Defect;
import com.devpulse.backend.defect.entity.DefectStatus;
import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.service.InsufficientWorkspaceRoleException;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Pure, centralized policy enforcing the exact approved QA defect state-transition matrix,
 * role-based permissions, strict separation of duties, and required transition fields.
 *
 * <p>Direct {@code RESOLVED -> CLOSED} is permanently forbidden.
 * Developer-proposed {@code NOT_A_BUG} and {@code CANNOT_REPRODUCE} dispositions must enter
 * {@link DefectStatus#PENDING_QA_REVIEW} rather than finalizing directly.
 */
@Component
public class DefectTransitionPolicy {

    private static final int MIN_JUSTIFICATION_LENGTH = 10;
    private static final int MIN_SHORT_REASON_LENGTH = 5;

    private static final Map<DefectStatus, Set<DefectStatus>> ALLOWED_TRANSITIONS = buildAllowedTransitions();

    private final WorkspaceAuthorizationService authorizationService;

    public DefectTransitionPolicy(WorkspaceAuthorizationService authorizationService) {
        this.authorizationService = authorizationService;
    }

    public void validateTransition(
            Defect defect,
            WorkspaceMember actorMembership,
            UUID actorUserId,
            DefectTransitionRequest request
    ) {
        DefectStatus from = defect.getStatus();
        DefectStatus to = request.targetStatus();

        Set<DefectStatus> allowedTargets = ALLOWED_TRANSITIONS.getOrDefault(from, Set.of());
        if (!allowedTargets.contains(to)) {
            if (from == DefectStatus.RESOLVED && to == DefectStatus.CLOSED) {
                throw new InvalidDefectTransitionException(
                        "Direct transition from RESOLVED to CLOSED is forbidden; QA must verify the defect first"
                );
            }
            throw new InvalidDefectTransitionException(
                    "Transition from " + from + " to " + to + " is not allowed"
            );
        }

        boolean isAdmin = authorizationService.isQaAdmin(actorMembership);
        QaRole qaRole = actorMembership.getQaRole() != null ? actorMembership.getQaRole() : QaRole.NONE;
        boolean isAssignee = defect.getAssignee() != null && actorUserId.equals(defect.getAssignee().getId());

        switch (from) {
            case NEW -> validateFromNew(to, isAdmin, qaRole, request);
            case TRIAGED -> validateFromTriaged(to, isAdmin, qaRole, isAssignee, request);
            case IN_PROGRESS -> validateFromInProgress(to, isAdmin, qaRole, isAssignee, request);
            case PENDING_QA_REVIEW -> validateFromPendingQaReview(defect, actorUserId, to, isAdmin, qaRole, request);
            case RESOLVED -> validateFromResolved(defect, actorUserId, to, isAdmin, qaRole, request);
            case VERIFIED -> validateFromVerified(to, isAdmin, qaRole, request);
            case REOPENED -> validateFromReopened(to, isAdmin, qaRole, isAssignee, request);
            case CLOSED, DUPLICATE -> validateFromClosedOrDuplicate(to, isAdmin, qaRole, request);
            case NOT_A_BUG, CANNOT_REPRODUCE -> validateFromQaFinalDisposition(to, isAdmin, qaRole, request);
            case DEFERRED -> validateFromDeferred(to, isAdmin, qaRole, request);
        }
    }

    public boolean isTransitionAllowed(DefectStatus from, DefectStatus to) {
        return ALLOWED_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    private void validateFromNew(DefectStatus to, boolean isAdmin, QaRole qaRole, DefectTransitionRequest req) {
        switch (to) {
            case TRIAGED -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA_LEAD, QaRole.PROJECT_MANAGER);
                if (req.assigneeId() == null) {
                    throw new IllegalArgumentException("assigneeId is required when triaging a defect");
                }
            }
            case NOT_A_BUG, CANNOT_REPRODUCE -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA, QaRole.QA_LEAD);
                requireMinLength(req.resolutionNotes(), MIN_JUSTIFICATION_LENGTH,
                        "resolutionNotes must be at least 10 characters");
            }
            case DUPLICATE -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA, QaRole.QA_LEAD);
                requireDuplicateAndNotes(req);
            }
            case DEFERRED -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA_LEAD, QaRole.PROJECT_MANAGER);
                requireMinLength(req.resolutionNotes(), MIN_JUSTIFICATION_LENGTH,
                        "resolutionNotes must be at least 10 characters when deferring");
            }
            default -> throw new InvalidDefectTransitionException("Transition from NEW to " + to + " is not allowed");
        }
    }

    private void validateFromTriaged(
            DefectStatus to,
            boolean isAdmin,
            QaRole qaRole,
            boolean isAssignee,
            DefectTransitionRequest req
    ) {
        switch (to) {
            case IN_PROGRESS -> requireAssigneeOrAdmin(isAdmin, qaRole, isAssignee);
            case PENDING_QA_REVIEW -> {
                requireAssigneeOrAdmin(isAdmin, qaRole, isAssignee);
                requirePendingReviewFields(req);
            }
            case NOT_A_BUG, CANNOT_REPRODUCE -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA, QaRole.QA_LEAD);
                requireMinLength(req.resolutionNotes(), MIN_JUSTIFICATION_LENGTH,
                        "resolutionNotes must be at least 10 characters");
            }
            case DUPLICATE -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA, QaRole.QA_LEAD);
                requireDuplicateAndNotes(req);
            }
            case DEFERRED -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA_LEAD, QaRole.PROJECT_MANAGER);
                requireMinLength(req.resolutionNotes(), MIN_JUSTIFICATION_LENGTH,
                        "resolutionNotes must be at least 10 characters when deferring");
            }
            default -> throw new InvalidDefectTransitionException("Transition from TRIAGED to " + to + " is not allowed");
        }
    }

    private void validateFromInProgress(
            DefectStatus to,
            boolean isAdmin,
            QaRole qaRole,
            boolean isAssignee,
            DefectTransitionRequest req
    ) {
        switch (to) {
            case RESOLVED -> {
                requireAssigneeOrAdmin(isAdmin, qaRole, isAssignee);
                requireMinLength(req.resolutionNotes(), MIN_JUSTIFICATION_LENGTH,
                        "resolutionNotes must be at least 10 characters when resolving");
                if (req.fixedInBuild() == null || req.fixedInBuild().isBlank()) {
                    throw new IllegalArgumentException("fixedInBuild is required when resolving a defect");
                }
            }
            case PENDING_QA_REVIEW -> {
                requireAssigneeOrAdmin(isAdmin, qaRole, isAssignee);
                requirePendingReviewFields(req);
            }
            case TRIAGED -> {
                if (!isAdmin && qaRole != QaRole.QA_LEAD && !(qaRole == QaRole.DEVELOPER && isAssignee)) {
                    throw new InsufficientWorkspaceRoleException("Insufficient QA permissions to return defect to triage");
                }
                requireMinLength(req.reason(), MIN_SHORT_REASON_LENGTH,
                        "reason must be at least 5 characters when returning to triage");
            }
            case DEFERRED -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA_LEAD, QaRole.PROJECT_MANAGER);
                requireMinLength(req.resolutionNotes(), MIN_JUSTIFICATION_LENGTH,
                        "resolutionNotes must be at least 10 characters when deferring");
            }
            default -> throw new InvalidDefectTransitionException("Transition from IN_PROGRESS to " + to + " is not allowed");
        }
    }

    private void validateFromPendingQaReview(
            Defect defect,
            UUID actorUserId,
            DefectStatus to,
            boolean isAdmin,
            QaRole qaRole,
            DefectTransitionRequest req
    ) {
        switch (to) {
            case NOT_A_BUG, CANNOT_REPRODUCE -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA, QaRole.QA_LEAD);
                UUID proposerId = defect.getProposedResolutionBy() != null
                        ? defect.getProposedResolutionBy().getId()
                        : null;
                if (proposerId != null && proposerId.equals(actorUserId)) {
                    throw new InsufficientWorkspaceRoleException(
                            "Separation of duties violation: the user who proposed this disposition cannot confirm it"
                    );
                }
            }
            case REOPENED -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA, QaRole.QA_LEAD);
                requireMinLength(req.reason(), MIN_JUSTIFICATION_LENGTH,
                        "reopen reason must be at least 10 characters");
            }
            case TRIAGED -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA_LEAD);
                requireMinLength(req.reason(), MIN_SHORT_REASON_LENGTH,
                        "reason must be at least 5 characters when returning to triage");
            }
            default -> throw new InvalidDefectTransitionException(
                    "Transition from PENDING_QA_REVIEW to " + to + " is not allowed"
            );
        }
    }

    private void validateFromResolved(
            Defect defect,
            UUID actorUserId,
            DefectStatus to,
            boolean isAdmin,
            QaRole qaRole,
            DefectTransitionRequest req
    ) {
        switch (to) {
            case VERIFIED -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA, QaRole.QA_LEAD);
                UUID resolverId = defect.getLastResolvedBy() != null
                        ? defect.getLastResolvedBy().getId()
                        : null;
                if (resolverId != null && resolverId.equals(actorUserId)) {
                    throw new InsufficientWorkspaceRoleException(
                            "Separation of duties violation: the developer who resolved this defect cannot verify it"
                    );
                }
            }
            case REOPENED -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA, QaRole.QA_LEAD);
                requireMinLength(req.reason(), MIN_JUSTIFICATION_LENGTH,
                        "reopen reason must be at least 10 characters");
            }
            default -> throw new InvalidDefectTransitionException("Transition from RESOLVED to " + to + " is not allowed");
        }
    }

    private void validateFromVerified(DefectStatus to, boolean isAdmin, QaRole qaRole, DefectTransitionRequest req) {
        switch (to) {
            case CLOSED -> requireAnyRole(isAdmin, qaRole, QaRole.QA, QaRole.QA_LEAD);
            case REOPENED -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA, QaRole.QA_LEAD);
                requireMinLength(req.reason(), MIN_JUSTIFICATION_LENGTH,
                        "reopen reason must be at least 10 characters");
            }
            default -> throw new InvalidDefectTransitionException("Transition from VERIFIED to " + to + " is not allowed");
        }
    }

    private void validateFromReopened(
            DefectStatus to,
            boolean isAdmin,
            QaRole qaRole,
            boolean isAssignee,
            DefectTransitionRequest req
    ) {
        switch (to) {
            case TRIAGED -> requireAnyRole(isAdmin, qaRole, QaRole.QA_LEAD, QaRole.PROJECT_MANAGER);
            case IN_PROGRESS -> requireAssigneeOrAdmin(isAdmin, qaRole, isAssignee);
            case DUPLICATE -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA, QaRole.QA_LEAD);
                requireDuplicateAndNotes(req);
            }
            case DEFERRED -> {
                requireAnyRole(isAdmin, qaRole, QaRole.QA_LEAD, QaRole.PROJECT_MANAGER);
                requireMinLength(req.resolutionNotes(), MIN_JUSTIFICATION_LENGTH,
                        "resolutionNotes must be at least 10 characters when deferring");
            }
            default -> throw new InvalidDefectTransitionException("Transition from REOPENED to " + to + " is not allowed");
        }
    }

    private void validateFromClosedOrDuplicate(
            DefectStatus to,
            boolean isAdmin,
            QaRole qaRole,
            DefectTransitionRequest req
    ) {
        if (to == DefectStatus.REOPENED) {
            requireAnyRole(isAdmin, qaRole, QaRole.QA_LEAD);
            requireMinLength(req.reason(), MIN_JUSTIFICATION_LENGTH,
                    "reopen reason must be at least 10 characters");
            return;
        }
        throw new InvalidDefectTransitionException("Only REOPENED is allowed from CLOSED or DUPLICATE");
    }

    private void validateFromQaFinalDisposition(
            DefectStatus to,
            boolean isAdmin,
            QaRole qaRole,
            DefectTransitionRequest req
    ) {
        if (to == DefectStatus.REOPENED) {
            requireAnyRole(isAdmin, qaRole, QaRole.QA, QaRole.QA_LEAD);
            requireMinLength(req.reason(), MIN_JUSTIFICATION_LENGTH,
                    "reopen reason must be at least 10 characters");
            return;
        }
        throw new InvalidDefectTransitionException("Only REOPENED is allowed from NOT_A_BUG or CANNOT_REPRODUCE");
    }

    private void validateFromDeferred(DefectStatus to, boolean isAdmin, QaRole qaRole, DefectTransitionRequest req) {
        if (to == DefectStatus.TRIAGED || to == DefectStatus.REOPENED) {
            requireAnyRole(isAdmin, qaRole, QaRole.QA_LEAD, QaRole.PROJECT_MANAGER);
            requireMinLength(req.reason(), MIN_SHORT_REASON_LENGTH,
                    "reason must be at least 5 characters when reactivating a deferred defect");
            return;
        }
        throw new InvalidDefectTransitionException("Transition from DEFERRED to " + to + " is not allowed");
    }

    private void requireAnyRole(boolean isAdmin, QaRole actual, QaRole... allowed) {
        if (isAdmin) {
            return;
        }
        for (QaRole role : allowed) {
            if (actual == role) {
                return;
            }
        }
        throw new InsufficientWorkspaceRoleException("Insufficient QA permissions for this transition");
    }

    private void requireAssigneeOrAdmin(boolean isAdmin, QaRole qaRole, boolean isAssignee) {
        if (isAdmin) {
            return;
        }
        if (qaRole != QaRole.DEVELOPER || !isAssignee) {
            throw new InsufficientWorkspaceRoleException(
                    "Only the assigned DEVELOPER (or workspace ADMIN) can perform this transition"
            );
        }
    }

    private void requirePendingReviewFields(DefectTransitionRequest req) {
        if (req.proposedResolutionType() == null) {
            throw new IllegalArgumentException(
                    "proposedResolutionType (NOT_A_BUG or CANNOT_REPRODUCE) is required for PENDING_QA_REVIEW"
            );
        }
        requireMinLength(req.resolutionNotes(), MIN_JUSTIFICATION_LENGTH,
                "resolutionNotes must be at least 10 characters when requesting QA review");
    }

    private void requireDuplicateAndNotes(DefectTransitionRequest req) {
        if (req.duplicateOfDefectId() == null) {
            throw new IllegalArgumentException("duplicateOfDefectId is required when marking a defect DUPLICATE");
        }
        requireMinLength(req.resolutionNotes(), MIN_JUSTIFICATION_LENGTH,
                "resolutionNotes must be at least 10 characters when marking a defect DUPLICATE");
    }

    private void requireMinLength(String value, int minLen, String message) {
        if (value == null || value.trim().length() < minLen) {
            throw new IllegalArgumentException(message);
        }
    }

    private static Map<DefectStatus, Set<DefectStatus>> buildAllowedTransitions() {
        Map<DefectStatus, Set<DefectStatus>> map = new EnumMap<>(DefectStatus.class);
        map.put(DefectStatus.NEW, Set.of(
                DefectStatus.TRIAGED,
                DefectStatus.NOT_A_BUG,
                DefectStatus.DUPLICATE,
                DefectStatus.DEFERRED,
                DefectStatus.CANNOT_REPRODUCE
        ));
        map.put(DefectStatus.TRIAGED, Set.of(
                DefectStatus.IN_PROGRESS,
                DefectStatus.PENDING_QA_REVIEW,
                DefectStatus.NOT_A_BUG,
                DefectStatus.DUPLICATE,
                DefectStatus.DEFERRED,
                DefectStatus.CANNOT_REPRODUCE
        ));
        map.put(DefectStatus.IN_PROGRESS, Set.of(
                DefectStatus.RESOLVED,
                DefectStatus.PENDING_QA_REVIEW,
                DefectStatus.TRIAGED,
                DefectStatus.DEFERRED
        ));
        map.put(DefectStatus.PENDING_QA_REVIEW, Set.of(
                DefectStatus.NOT_A_BUG,
                DefectStatus.CANNOT_REPRODUCE,
                DefectStatus.REOPENED,
                DefectStatus.TRIAGED
        ));
        map.put(DefectStatus.RESOLVED, Set.of(
                DefectStatus.VERIFIED,
                DefectStatus.REOPENED
        ));
        map.put(DefectStatus.VERIFIED, Set.of(
                DefectStatus.CLOSED,
                DefectStatus.REOPENED
        ));
        map.put(DefectStatus.REOPENED, Set.of(
                DefectStatus.TRIAGED,
                DefectStatus.IN_PROGRESS,
                DefectStatus.DUPLICATE,
                DefectStatus.DEFERRED
        ));
        map.put(DefectStatus.CLOSED, Set.of(DefectStatus.REOPENED));
        map.put(DefectStatus.DUPLICATE, Set.of(DefectStatus.REOPENED));
        map.put(DefectStatus.NOT_A_BUG, Set.of(DefectStatus.REOPENED));
        map.put(DefectStatus.CANNOT_REPRODUCE, Set.of(DefectStatus.REOPENED));
        map.put(DefectStatus.DEFERRED, Set.of(DefectStatus.TRIAGED, DefectStatus.REOPENED));
        return map;
    }
}
