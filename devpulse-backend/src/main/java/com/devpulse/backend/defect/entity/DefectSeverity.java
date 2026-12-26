package com.devpulse.backend.defect.entity;

/**
 * Technical impact severity of a QA defect (independent from business priority).
 */
public enum DefectSeverity {
    BLOCKER,
    CRITICAL,
    MAJOR,
    MINOR,
    TRIVIAL
}
