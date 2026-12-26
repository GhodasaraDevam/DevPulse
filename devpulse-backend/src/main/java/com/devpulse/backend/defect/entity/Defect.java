package com.devpulse.backend.defect.entity;

import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.Workspace;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Dedicated JPA aggregate representing a QA defect with an independent lifecycle,
 * explicit ownership, separation-of-duties tracking, archival-first preservation,
 * and an optional {@code linkedIssue} bridge to DevPulse issues.
 */
@Entity
@Table(name = "defects")
public class Defect {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_id", nullable = false, updatable = false)
    private Workspace workspace;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", nullable = false, updatable = false)
    private Project project;

    @Column(name = "defect_key", nullable = false, updatable = false, length = 45)
    private String defectKey;

    @Column(name = "title", nullable = false, length = 250)
    private String title;

    @Column(name = "description", columnDefinition = "text")
    private String description;

    @Column(name = "module", length = 120)
    private String module;

    @Enumerated(EnumType.STRING)
    @Column(name = "environment", length = 30)
    private DefectEnvironment environment;

    @Column(name = "environment_details", length = 255)
    private String environmentDetails;

    @Column(name = "found_in_build", nullable = false, length = 100)
    private String foundInBuild;

    @Column(name = "fixed_in_build", length = 100)
    private String fixedInBuild;

    @Column(name = "steps_to_reproduce", nullable = false, columnDefinition = "text")
    private String stepsToReproduce;

    @Column(name = "expected_result", nullable = false, columnDefinition = "text")
    private String expectedResult;

    @Column(name = "actual_result", nullable = false, columnDefinition = "text")
    private String actualResult;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", nullable = false, length = 20)
    private DefectSeverity severity;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority", nullable = false, length = 20)
    private DefectPriority priority;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private DefectStatus status = DefectStatus.NEW;

    @Enumerated(EnumType.STRING)
    @Column(name = "resolution_type", length = 30)
    private DefectResolutionType resolutionType;

    @Enumerated(EnumType.STRING)
    @Column(name = "proposed_resolution_type", length = 30)
    private DefectProposedResolutionType proposedResolutionType;

    @Column(name = "resolution_notes", columnDefinition = "text")
    private String resolutionNotes;

    @Column(name = "reopen_reason", columnDefinition = "text")
    private String reopenReason;

    @Column(name = "reopen_count", nullable = false)
    private int reopenCount = 0;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reporter_id")
    private User reporter;

    @Column(name = "reporter_name_snapshot", nullable = false, updatable = false, length = 150)
    private String reporterNameSnapshot;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assignee_id")
    private User assignee;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "qa_owner_id")
    private User qaOwner;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "last_resolved_by")
    private User lastResolvedBy;

    @Column(name = "last_resolved_by_name_snapshot", length = 150)
    private String lastResolvedByNameSnapshot;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "proposed_resolution_by")
    private User proposedResolutionBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "verified_by")
    private User verifiedBy;

    @Column(name = "verified_by_name_snapshot", length = 150)
    private String verifiedByNameSnapshot;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "closed_by")
    private User closedBy;

    @Column(name = "closed_by_name_snapshot", length = 150)
    private String closedByNameSnapshot;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "duplicate_of_defect_id")
    private Defect duplicateOf;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "linked_issue_id")
    private Issue linkedIssue;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "is_archived", nullable = false)
    private boolean archived = false;

    @Column(name = "archived_at")
    private Instant archivedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "archived_by")
    private User archivedBy;

    @Column(name = "archived_by_name_snapshot", length = 150)
    private String archivedByNameSnapshot;

    @Column(name = "archive_reason", columnDefinition = "text")
    private String archiveReason;

    @Column(name = "triaged_at")
    private Instant triagedAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "review_requested_at")
    private Instant reviewRequestedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "reopened_at")
    private Instant reopenedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version = 0L;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Defect() {
    }

    public Defect(
            Workspace workspace,
            Project project,
            String defectKey,
            String title,
            String description,
            String module,
            DefectEnvironment environment,
            String environmentDetails,
            String foundInBuild,
            String stepsToReproduce,
            String expectedResult,
            String actualResult,
            DefectSeverity severity,
            DefectPriority priority,
            User reporter,
            String reporterNameSnapshot,
            User assignee,
            User qaOwner,
            Issue linkedIssue,
            LocalDate dueDate
    ) {
        this.workspace = workspace;
        this.project = project;
        this.defectKey = defectKey;
        this.title = title;
        this.description = description;
        this.module = module;
        this.environment = environment;
        this.environmentDetails = environmentDetails;
        this.foundInBuild = foundInBuild;
        this.stepsToReproduce = stepsToReproduce;
        this.expectedResult = expectedResult;
        this.actualResult = actualResult;
        this.severity = severity;
        this.priority = priority;
        this.status = DefectStatus.NEW;
        this.reporter = reporter;
        this.reporterNameSnapshot = reporterNameSnapshot;
        this.assignee = assignee;
        this.qaOwner = qaOwner;
        this.linkedIssue = linkedIssue;
        this.dueDate = dueDate;
    }

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        if (this.updatedAt == null) {
            this.updatedAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Workspace getWorkspace() {
        return workspace;
    }

    public Project getProject() {
        return project;
    }

    public String getDefectKey() {
        return defectKey;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getModule() {
        return module;
    }

    public void setModule(String module) {
        this.module = module;
    }

    public DefectEnvironment getEnvironment() {
        return environment;
    }

    public void setEnvironment(DefectEnvironment environment) {
        this.environment = environment;
    }

    public String getEnvironmentDetails() {
        return environmentDetails;
    }

    public void setEnvironmentDetails(String environmentDetails) {
        this.environmentDetails = environmentDetails;
    }

    public String getFoundInBuild() {
        return foundInBuild;
    }

    public void setFoundInBuild(String foundInBuild) {
        this.foundInBuild = foundInBuild;
    }

    public String getFixedInBuild() {
        return fixedInBuild;
    }

    public void setFixedInBuild(String fixedInBuild) {
        this.fixedInBuild = fixedInBuild;
    }

    public String getStepsToReproduce() {
        return stepsToReproduce;
    }

    public void setStepsToReproduce(String stepsToReproduce) {
        this.stepsToReproduce = stepsToReproduce;
    }

    public String getExpectedResult() {
        return expectedResult;
    }

    public void setExpectedResult(String expectedResult) {
        this.expectedResult = expectedResult;
    }

    public String getActualResult() {
        return actualResult;
    }

    public void setActualResult(String actualResult) {
        this.actualResult = actualResult;
    }

    public DefectSeverity getSeverity() {
        return severity;
    }

    public void setSeverity(DefectSeverity severity) {
        this.severity = severity;
    }

    public DefectPriority getPriority() {
        return priority;
    }

    public void setPriority(DefectPriority priority) {
        this.priority = priority;
    }

    public DefectStatus getStatus() {
        return status;
    }

    public void setStatus(DefectStatus status) {
        this.status = status;
    }

    public DefectResolutionType getResolutionType() {
        return resolutionType;
    }

    public void setResolutionType(DefectResolutionType resolutionType) {
        this.resolutionType = resolutionType;
    }

    public DefectProposedResolutionType getProposedResolutionType() {
        return proposedResolutionType;
    }

    public void setProposedResolutionType(DefectProposedResolutionType proposedResolutionType) {
        this.proposedResolutionType = proposedResolutionType;
    }

    public String getResolutionNotes() {
        return resolutionNotes;
    }

    public void setResolutionNotes(String resolutionNotes) {
        this.resolutionNotes = resolutionNotes;
    }

    public String getReopenReason() {
        return reopenReason;
    }

    public void setReopenReason(String reopenReason) {
        this.reopenReason = reopenReason;
    }

    public int getReopenCount() {
        return reopenCount;
    }

    public void setReopenCount(int reopenCount) {
        this.reopenCount = reopenCount;
    }

    public User getReporter() {
        return reporter;
    }

    public String getReporterNameSnapshot() {
        return reporterNameSnapshot;
    }

    public User getAssignee() {
        return assignee;
    }

    public void setAssignee(User assignee) {
        this.assignee = assignee;
    }

    public User getQaOwner() {
        return qaOwner;
    }

    public void setQaOwner(User qaOwner) {
        this.qaOwner = qaOwner;
    }

    public User getLastResolvedBy() {
        return lastResolvedBy;
    }

    public void setLastResolvedBy(User lastResolvedBy) {
        this.lastResolvedBy = lastResolvedBy;
    }

    public String getLastResolvedByNameSnapshot() {
        return lastResolvedByNameSnapshot;
    }

    public void setLastResolvedByNameSnapshot(String lastResolvedByNameSnapshot) {
        this.lastResolvedByNameSnapshot = lastResolvedByNameSnapshot;
    }

    public User getProposedResolutionBy() {
        return proposedResolutionBy;
    }

    public void setProposedResolutionBy(User proposedResolutionBy) {
        this.proposedResolutionBy = proposedResolutionBy;
    }

    public User getVerifiedBy() {
        return verifiedBy;
    }

    public void setVerifiedBy(User verifiedBy) {
        this.verifiedBy = verifiedBy;
    }

    public String getVerifiedByNameSnapshot() {
        return verifiedByNameSnapshot;
    }

    public void setVerifiedByNameSnapshot(String verifiedByNameSnapshot) {
        this.verifiedByNameSnapshot = verifiedByNameSnapshot;
    }

    public User getClosedBy() {
        return closedBy;
    }

    public void setClosedBy(User closedBy) {
        this.closedBy = closedBy;
    }

    public String getClosedByNameSnapshot() {
        return closedByNameSnapshot;
    }

    public void setClosedByNameSnapshot(String closedByNameSnapshot) {
        this.closedByNameSnapshot = closedByNameSnapshot;
    }

    public Defect getDuplicateOf() {
        return duplicateOf;
    }

    public void setDuplicateOf(Defect duplicateOf) {
        this.duplicateOf = duplicateOf;
    }

    public Issue getLinkedIssue() {
        return linkedIssue;
    }

    public void setLinkedIssue(Issue linkedIssue) {
        this.linkedIssue = linkedIssue;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public void setDueDate(LocalDate dueDate) {
        this.dueDate = dueDate;
    }

    public boolean isArchived() {
        return archived;
    }

    public void setArchived(boolean archived) {
        this.archived = archived;
    }

    public Instant getArchivedAt() {
        return archivedAt;
    }

    public void setArchivedAt(Instant archivedAt) {
        this.archivedAt = archivedAt;
    }

    public User getArchivedBy() {
        return archivedBy;
    }

    public void setArchivedBy(User archivedBy) {
        this.archivedBy = archivedBy;
    }

    public String getArchivedByNameSnapshot() {
        return archivedByNameSnapshot;
    }

    public void setArchivedByNameSnapshot(String archivedByNameSnapshot) {
        this.archivedByNameSnapshot = archivedByNameSnapshot;
    }

    public String getArchiveReason() {
        return archiveReason;
    }

    public void setArchiveReason(String archiveReason) {
        this.archiveReason = archiveReason;
    }

    public Instant getTriagedAt() {
        return triagedAt;
    }

    public void setTriagedAt(Instant triagedAt) {
        this.triagedAt = triagedAt;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getReviewRequestedAt() {
        return reviewRequestedAt;
    }

    public void setReviewRequestedAt(Instant reviewRequestedAt) {
        this.reviewRequestedAt = reviewRequestedAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public void setResolvedAt(Instant resolvedAt) {
        this.resolvedAt = resolvedAt;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }

    public void setVerifiedAt(Instant verifiedAt) {
        this.verifiedAt = verifiedAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public void setClosedAt(Instant closedAt) {
        this.closedAt = closedAt;
    }

    public Instant getReopenedAt() {
        return reopenedAt;
    }

    public void setReopenedAt(Instant reopenedAt) {
        this.reopenedAt = reopenedAt;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Defect other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return "Defect{id=" + id + ", defectKey='" + defectKey + "', status=" + status + ", version=" + version + "}";
    }
}
