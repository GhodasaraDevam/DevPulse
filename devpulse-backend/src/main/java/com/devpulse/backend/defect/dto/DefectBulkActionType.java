package com.devpulse.backend.defect.dto;

/**
 * Supported safe bulk operations on defects.
 */
public enum DefectBulkActionType {
    ASSIGN_DEVELOPER,
    ASSIGN_QA_OWNER,
    SET_PRIORITY,
    SET_SEVERITY,
    DEFER,
    VERIFY,
    CLOSE
}
