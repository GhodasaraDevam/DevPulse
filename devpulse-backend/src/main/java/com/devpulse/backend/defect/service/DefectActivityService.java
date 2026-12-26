package com.devpulse.backend.defect.service;

import com.devpulse.backend.defect.entity.Defect;
import com.devpulse.backend.defect.entity.DefectActivity;
import com.devpulse.backend.defect.entity.DefectActivityType;
import com.devpulse.backend.defect.repository.DefectActivityRepository;
import com.devpulse.backend.user.entity.User;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Append-only audit recording service for QA defects.
 * Must always execute within the caller's business transaction ({@link Propagation#MANDATORY}).
 */
@Service
public class DefectActivityService {

    private static final String REQUEST_ID_MDC_KEY = "requestId";

    private final DefectActivityRepository activityRepository;

    public DefectActivityService(DefectActivityRepository activityRepository) {
        this.activityRepository = activityRepository;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public DefectActivity recordActivity(
            Defect defect,
            User actor,
            String actorRoleSnapshot,
            DefectActivityType activityType,
            String fieldName,
            Map<String, Object> previousValue,
            Map<String, Object> newValue,
            String reason,
            String description,
            Map<String, Object> metadata
    ) {
        String actorNameSnapshot = actor != null ? actor.getFullName() : "System";
        String roleSnapshot = (actorRoleSnapshot != null && !actorRoleSnapshot.isBlank())
                ? actorRoleSnapshot
                : "SYSTEM";
        String requestId = MDC.get(REQUEST_ID_MDC_KEY);

        DefectActivity activity = new DefectActivity(
                defect,
                actor,
                actorNameSnapshot,
                roleSnapshot,
                activityType,
                fieldName,
                previousValue,
                newValue,
                reason,
                description,
                metadata,
                requestId
        );
        return activityRepository.save(activity);
    }
}
