package com.devpulse.backend.defect.service;

import com.devpulse.backend.defect.dto.AssignDefectRequest;
import com.devpulse.backend.defect.dto.DefectBulkActionRequest;
import com.devpulse.backend.defect.dto.DefectBulkActionResponse;
import com.devpulse.backend.defect.dto.DefectBulkActionResponse.ItemResult;
import com.devpulse.backend.defect.dto.DefectResponse;
import com.devpulse.backend.defect.dto.DefectTransitionRequest;
import com.devpulse.backend.defect.dto.UpdateDefectRequest;
import com.devpulse.backend.defect.entity.Defect;
import com.devpulse.backend.defect.entity.DefectStatus;
import com.devpulse.backend.defect.repository.DefectRepository;
import com.devpulse.backend.workspace.service.InsufficientWorkspaceRoleException;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Executes safe bulk defect operations (max 50 items).
 * Each defect runs in its own isolated transaction ({@code REQUIRES_NEW}) so one failure
 * never rolls back valid sibling updates.
 */
@Service
public class DefectBulkService {

    private final DefectRepository defectRepository;
    private final DefectService defectService;
    private final WorkspaceAuthorizationService authorizationService;
    private final TransactionTemplate requiresNewTx;

    public DefectBulkService(
            DefectRepository defectRepository,
            DefectService defectService,
            WorkspaceAuthorizationService authorizationService,
            PlatformTransactionManager transactionManager
    ) {
        this.defectRepository = defectRepository;
        this.defectService = defectService;
        this.authorizationService = authorizationService;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public DefectBulkActionResponse executeBulk(
            UUID workspaceId,
            UUID actorUserId,
            DefectBulkActionRequest request
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);

        List<ItemResult> results = new ArrayList<>();
        int succeeded = 0;
        int failed = 0;

        for (DefectBulkActionRequest.Item item : request.items()) {
            ItemResult result = processSingleItem(workspaceId, actorUserId, request, item);
            results.add(result);
            if ("SUCCESS".equals(result.status())) {
                succeeded++;
            } else {
                failed++;
            }
        }

        return new DefectBulkActionResponse(request.items().size(), succeeded, failed, results);
    }

    private ItemResult processSingleItem(
            UUID workspaceId,
            UUID actorUserId,
            DefectBulkActionRequest request,
            DefectBulkActionRequest.Item item
    ) {
        try {
            DefectResponse updated = requiresNewTx.execute(status -> {
                Defect defect = defectRepository.findByIdAndWorkspaceId(item.defectId(), workspaceId)
                        .orElseThrow(() -> new DefectNotFoundException("Defect not found"));
                UUID projectId = defect.getProject().getId();

                return switch (request.action()) {
                    case ASSIGN_DEVELOPER -> defectService.assignDefect(
                            workspaceId, projectId, item.defectId(), actorUserId,
                            new AssignDefectRequest(item.version(), request.assigneeId(), false, null, false)
                    );
                    case ASSIGN_QA_OWNER -> defectService.assignDefect(
                            workspaceId, projectId, item.defectId(), actorUserId,
                            new AssignDefectRequest(item.version(), null, false, request.qaOwnerId(), false)
                    );
                    case SET_PRIORITY -> defectService.updateDefect(
                            workspaceId, projectId, item.defectId(), actorUserId,
                            new UpdateDefectRequest(
                                    item.version(), null, null, null, null, null, null, null, null, null,
                                    null, request.priority(), null, false, null, null
                            )
                    );
                    case SET_SEVERITY -> defectService.updateDefect(
                            workspaceId, projectId, item.defectId(), actorUserId,
                            new UpdateDefectRequest(
                                    item.version(), null, null, null, null, null, null, null, null, null,
                                    request.severity(), null, null, false, null, null
                            )
                    );
                    case DEFER -> defectService.transitionDefect(
                            workspaceId, projectId, item.defectId(), actorUserId,
                            new DefectTransitionRequest(
                                    item.version(), DefectStatus.DEFERRED, request.reason(),
                                    request.resolutionNotes(), null, null, null, null, null
                            )
                    );
                    case VERIFY -> defectService.transitionDefect(
                            workspaceId, projectId, item.defectId(), actorUserId,
                            new DefectTransitionRequest(
                                    item.version(), DefectStatus.VERIFIED, request.reason(),
                                    null, null, null, null, null, null
                            )
                    );
                    case CLOSE -> defectService.transitionDefect(
                            workspaceId, projectId, item.defectId(), actorUserId,
                            new DefectTransitionRequest(
                                    item.version(), DefectStatus.CLOSED, request.reason(),
                                    null, null, null, null, null, null
                            )
                    );
                };
            });
            return ItemResult.success(item.defectId(), updated != null ? updated.version() : null);
        } catch (DefectNotFoundException ex) {
            return ItemResult.failure(item.defectId(), "not_found", ex.getMessage());
        } catch (InsufficientWorkspaceRoleException ex) {
            return ItemResult.failure(item.defectId(), "forbidden", ex.getMessage());
        } catch (DefectVersionConflictException | ObjectOptimisticLockingFailureException ex) {
            return ItemResult.failure(item.defectId(), "version_conflict", ex.getMessage());
        } catch (InvalidDefectTransitionException | DefectConflictException ex) {
            return ItemResult.failure(item.defectId(), "conflict", ex.getMessage());
        } catch (IllegalArgumentException | InvalidDefectReferenceException ex) {
            return ItemResult.failure(item.defectId(), "bad_request", ex.getMessage());
        }
    }
}
