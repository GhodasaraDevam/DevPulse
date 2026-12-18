import { githubKeys } from '../../github/lib/github-query-keys.ts'
import {
  issueActivityKeys,
  issueAttachmentKeys,
  issueCommentKeys,
  issueKeys,
} from '../../issues/lib/issue-query-keys.ts'
import { projectKeys } from '../../projects/lib/project-query-keys.ts'
import { sprintKeys } from '../../sprints/lib/sprint-query-keys.ts'
import { workspaceKeys } from '../../workspace/lib/workspace-query-keys.ts'
import {
  ANALYTICS_RELEVANT_EVENT_TYPES,
  type AnalyticsInvalidationScheduler,
} from './analytics-invalidation-scheduler.ts'
import {
  extractUuidField,
  type WorkspaceEventEnvelope,
} from './workspace-event-contract.ts'

export interface QueryInvalidator {
  invalidateQueries: (filters: { queryKey: readonly unknown[] }) => Promise<void> | void
}

export type AnalyticsScheduleTarget = Pick<AnalyticsInvalidationScheduler, 'schedule'>

/**
 * Routes validated workspace WebSocket events to targeted React Query cache invalidations.
 * Never writes event payloads directly into the cache; REST refetches remain authoritative.
 */
export async function routeWorkspaceEvent(
  envelope: WorkspaceEventEnvelope,
  invalidator: QueryInvalidator,
  analyticsScheduler?: AnalyticsScheduleTarget,
): Promise<void> {
  const { eventType, workspaceId, payload } = envelope
  const keysToInvalidate: Array<readonly unknown[]> = []

  switch (eventType) {
    case 'WORKSPACE_CREATED':
    case 'WORKSPACE_UPDATED':
    case 'WORKSPACE_DELETED': {
      keysToInvalidate.push(workspaceKeys.all, workspaceKeys.detail(workspaceId))
      break
    }

    case 'PROJECT_CREATED':
    case 'PROJECT_UPDATED':
    case 'PROJECT_STATUS_CHANGED':
    case 'PROJECT_DELETED': {
      keysToInvalidate.push(projectKeys.all(workspaceId))
      const projectId = extractUuidField(payload, 'projectId')
      if (projectId) {
        keysToInvalidate.push(projectKeys.detail(workspaceId, projectId))
      }
      break
    }

    case 'ISSUE_CREATED':
    case 'ISSUE_DELETED': {
      const projectId = extractUuidField(payload, 'projectId')
      if (projectId) {
        keysToInvalidate.push(issueKeys.lists(workspaceId, projectId))
      }
      break
    }

    case 'ISSUE_UPDATED':
    case 'ISSUE_PRIORITY_CHANGED':
    case 'ISSUE_ASSIGNEE_CHANGED':
    case 'ISSUE_STATUS_CHANGED': {
      const projectId = extractUuidField(payload, 'projectId')
      const issueId = extractUuidField(payload, 'issueId')
      if (projectId) {
        keysToInvalidate.push(issueKeys.lists(workspaceId, projectId))
        if (issueId) {
          keysToInvalidate.push(
            issueKeys.detail(workspaceId, projectId, issueId),
            issueActivityKeys.issueAll(workspaceId, projectId, issueId),
          )
        }
      }
      break
    }

    case 'GITHUB_ISSUE_REFERENCED': {
      const projectId = extractUuidField(payload, 'projectId')
      const issueId = extractUuidField(payload, 'issueId')
      if (projectId) {
        keysToInvalidate.push(issueKeys.lists(workspaceId, projectId))
        if (issueId) {
          keysToInvalidate.push(
            issueKeys.detail(workspaceId, projectId, issueId),
            issueActivityKeys.issueAll(workspaceId, projectId, issueId),
            githubKeys.issueReferences(workspaceId, projectId, issueId),
          )
        }
      }
      break
    }

    case 'ISSUE_COMMENT_CREATED':
    case 'ISSUE_COMMENT_UPDATED':
    case 'ISSUE_COMMENT_DELETED': {
      const projectId = extractUuidField(payload, 'projectId')
      const issueId = extractUuidField(payload, 'issueId')
      if (projectId && issueId) {
        keysToInvalidate.push(
          issueCommentKeys.issueAll(workspaceId, projectId, issueId),
          issueActivityKeys.issueAll(workspaceId, projectId, issueId),
        )
      }
      break
    }

    case 'ISSUE_ATTACHMENT_ADDED':
    case 'ISSUE_ATTACHMENT_DELETED': {
      const projectId = extractUuidField(payload, 'projectId')
      const issueId = extractUuidField(payload, 'issueId')
      if (projectId && issueId) {
        keysToInvalidate.push(
          issueAttachmentKeys.issueAll(workspaceId, projectId, issueId),
          issueActivityKeys.issueAll(workspaceId, projectId, issueId),
        )
      }
      break
    }

    case 'SPRINT_CREATED':
    case 'SPRINT_UPDATED':
    case 'SPRINT_STARTED':
    case 'SPRINT_COMPLETED':
    case 'SPRINT_DELETED': {
      const projectId = extractUuidField(payload, 'projectId')
      const sprintId = extractUuidField(payload, 'sprintId')
      if (projectId) {
        keysToInvalidate.push(
          sprintKeys.lists(workspaceId, projectId),
          sprintKeys.assignedIssueIds(workspaceId, projectId),
        )
        if (sprintId) {
          keysToInvalidate.push(sprintKeys.detail(workspaceId, projectId, sprintId))
        }
      }
      break
    }

    case 'SPRINT_ISSUE_ASSIGNED':
    case 'SPRINT_ISSUE_REMOVED': {
      const projectId = extractUuidField(payload, 'projectId')
      const sprintId = extractUuidField(payload, 'sprintId')
      const issueId = extractUuidField(payload, 'issueId')
      if (projectId) {
        keysToInvalidate.push(
          sprintKeys.lists(workspaceId, projectId),
          sprintKeys.assignedIssueIds(workspaceId, projectId),
        )
        if (sprintId) {
          keysToInvalidate.push(
            sprintKeys.detail(workspaceId, projectId, sprintId),
            sprintKeys.issuesAll(workspaceId, projectId, sprintId),
          )
        }
        if (issueId) {
          keysToInvalidate.push(
            issueKeys.detail(workspaceId, projectId, issueId),
            issueActivityKeys.issueAll(workspaceId, projectId, issueId),
          )
        }
      }
      break
    }

    case 'GITHUB_REPOSITORY_CONNECTED':
    case 'GITHUB_REPOSITORY_DISCONNECTED':
    case 'GITHUB_APP_REPOSITORY_ACCESS_REVOKED':
    case 'GITHUB_APP_REPOSITORY_RESTORED': {
      const projectId = extractUuidField(payload, 'projectId')
      if (projectId) {
        keysToInvalidate.push(
          githubKeys.project(workspaceId, projectId),
          githubKeys.webhookHealth(workspaceId, projectId),
        )
      }
      break
    }

    case 'GITHUB_APP_INSTALLATION_SUSPENDED':
    case 'GITHUB_APP_INSTALLATION_REACTIVATED':
    case 'GITHUB_APP_INSTALLATION_DELETED': {
      keysToInvalidate.push(['workspaces', workspaceId, 'projects'])
      break
    }

    default:
      // Unknown or deferred event types are safely ignored.
      return
  }

  if (keysToInvalidate.length > 0) {
    await Promise.all(
      keysToInvalidate.map((queryKey) => invalidator.invalidateQueries({ queryKey })),
    )
  }

  if (analyticsScheduler && ANALYTICS_RELEVANT_EVENT_TYPES.has(eventType)) {
    const projectId = extractUuidField(payload, 'projectId')
    if (projectId) {
      analyticsScheduler.schedule(workspaceId, projectId)
    }
  }
}
