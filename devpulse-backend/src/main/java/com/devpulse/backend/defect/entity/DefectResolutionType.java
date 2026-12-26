package com.devpulse.backend.defect.entity;

/**
 * Final resolution classification recorded for a defect.
 */
public enum DefectResolutionType {
    FIXED,
    NOT_A_BUG,
    DUPLICATE,
    DEFERRED,
    CANNOT_REPRODUCE
}
