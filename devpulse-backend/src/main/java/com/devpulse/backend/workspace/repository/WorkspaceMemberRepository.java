package com.devpulse.backend.workspace.repository;

import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceMemberId;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link WorkspaceMember}.
 */
public interface WorkspaceMemberRepository extends JpaRepository<WorkspaceMember, WorkspaceMemberId> {

    @EntityGraph(attributePaths = {"workspace"})
    List<WorkspaceMember> findByIdUserId(UUID userId);

    @EntityGraph(attributePaths = {"user"})
    List<WorkspaceMember> findByIdWorkspaceId(UUID workspaceId);

    @EntityGraph(attributePaths = {"user"})
    List<WorkspaceMember> findByIdWorkspaceIdAndRoleIn(UUID workspaceId, Collection<WorkspaceRole> roles);

    @EntityGraph(attributePaths = {"user"})
    List<WorkspaceMember> findByIdWorkspaceIdAndQaRoleIn(UUID workspaceId, Collection<QaRole> qaRoles);

    Optional<WorkspaceMember> findByIdWorkspaceIdAndIdUserId(UUID workspaceId, UUID userId);

    long countByIdWorkspaceIdAndRole(UUID workspaceId, WorkspaceRole role);
}
