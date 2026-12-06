package com.devpulse.backend.issue.repository;

import com.devpulse.backend.issue.entity.IssueLabel;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link IssueLabel}.
 */
public interface IssueLabelRepository extends JpaRepository<IssueLabel, UUID> {

    List<IssueLabel> findByWorkspaceIdOrderByNameAsc(UUID workspaceId);

    Optional<IssueLabel> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    List<IssueLabel> findByWorkspaceIdAndIdIn(UUID workspaceId, Collection<UUID> ids);

    boolean existsByWorkspaceIdAndNameIgnoreCase(UUID workspaceId, String name);

    boolean existsByWorkspaceIdAndNameIgnoreCaseAndIdNot(UUID workspaceId, String name, UUID id);
}
