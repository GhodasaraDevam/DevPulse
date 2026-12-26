package com.devpulse.backend.defect.entity;

/**
 * Directional relationship type between two defects.
 */
public enum DefectLinkType {
    DUPLICATE_OF,
    REGRESSION_OF,
    RELATED_TO,
    BLOCKS
}
