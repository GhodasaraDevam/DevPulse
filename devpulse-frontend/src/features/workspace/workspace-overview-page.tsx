import { format } from 'date-fns'
import {
  AlertCircle,
  ArrowLeft,
  Calendar,
  Hash,
  RefreshCw,
  Settings,
  Shield,
  Users,
} from 'lucide-react'
import { Link } from 'react-router-dom'
import { PageHeader } from '@/components/shared/page-header'
import {
  Avatar,
  Badge,
  Button,
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
  EmptyState,
  LoadingState,
} from '@/components/ui'
import { buttonVariants } from '@/components/ui/button-variants'
import { WorkspaceRoleBadge } from '@/features/workspace/components/workspace-role-badge'
import { useActiveWorkspace } from '@/features/workspace/hooks/use-active-workspace'
import { useWorkspaceMembersQuery } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'
import { getInitials } from '@/lib/utils'
import type { NormalizedApiError } from '@/types/auth'

function formatIsoDate(iso: string): string {
  const parsed = new Date(iso)
  if (Number.isNaN(parsed.getTime())) return '—'
  return format(parsed, 'MMM d, yyyy')
}

function getWorkspaceErrorCopy(error: NormalizedApiError | null): {
  title: string
  description: string
} {
  if (!error) {
    return {
      title: 'Unable to load workspace',
      description: 'An unexpected error occurred while loading this workspace.',
    }
  }
  if (error.status === 404) {
    return {
      title: 'Workspace not found',
      description: 'This workspace does not exist or is no longer available.',
    }
  }
  if (error.status === 403) {
    return {
      title: 'Access restricted',
      description: 'You do not have permission to view this workspace.',
    }
  }
  if (error.status === 400) {
    return {
      title: 'Invalid workspace ID',
      description: 'The workspace identifier in the URL is not valid.',
    }
  }
  return {
    title: 'Unable to load workspace',
    description: error.message,
  }
}

export function WorkspaceOverviewPage() {
  const {
    workspaceId,
    workspace,
    isLoading,
    isFetching,
    isError,
    error,
    refetch,
  } = useActiveWorkspace()

  const membersQuery = useWorkspaceMembersQuery(workspaceId ?? undefined, Boolean(workspace))

  if (isLoading) {
    return <LoadingState label="Loading workspace..." />
  }

  if (isError || !workspace) {
    const { title, description } = getWorkspaceErrorCopy(error)
    return (
      <div className="space-y-6">
        <PageHeader
          title="Workspace Overview"
          actions={
            <Link to="/workspaces" className={buttonVariants({ variant: 'secondary', size: 'sm' })}>
              <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
              Back to workspaces
            </Link>
          }
        />

        <Card className="border-rose-200/80">
          <CardContent className="flex flex-col items-center justify-center gap-3 py-12 text-center">
            <div className="flex h-10 w-10 items-center justify-center rounded-lg border border-rose-200 bg-rose-50 text-rose-600">
              <AlertCircle className="h-5 w-5" aria-hidden="true" />
            </div>
            <div className="space-y-1">
              <h2 className="text-sm font-semibold text-slate-900">{title}</h2>
              <p className="max-w-md text-xs text-slate-500">{description}</p>
            </div>
            <div className="mt-1 flex items-center gap-2">
              <Link to="/workspaces" className={buttonVariants({ variant: 'secondary', size: 'sm' })}>
                All workspaces
              </Link>
              {error?.status !== 404 && error?.status !== 403 && error?.status !== 400 && (
                <Button
                  variant="primary"
                  size="sm"
                  onClick={refetch}
                  isLoading={isFetching}
                  disabled={isFetching}
                >
                  <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                  Retry
                </Button>
              )}
            </div>
          </CardContent>
        </Card>
      </div>
    )
  }

  const membersErrorMessage = membersQuery.isError
    ? normalizeApiError(membersQuery.error).message
    : null

  return (
    <div className="space-y-6">
      <PageHeader
        title={workspace.name}
        description={workspace.description || 'No description provided.'}
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <WorkspaceRoleBadge role={workspace.role} />
            <Link
              to={`/workspaces/${workspace.id}/settings`}
              className={buttonVariants({ variant: 'secondary', size: 'sm' })}
            >
              <Settings className="h-3.5 w-3.5" aria-hidden="true" />
              Settings
            </Link>
            <Link
              to="/workspaces"
              className={buttonVariants({ variant: 'secondary', size: 'sm' })}
            >
              <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
              All workspaces
            </Link>
          </div>
        }
      />

      {/* Workspace metadata */}
      <Card>
        <CardHeader>
          <CardTitle>Workspace Details</CardTitle>
          <CardDescription>Identity and membership metadata for this workspace.</CardDescription>
        </CardHeader>
        <CardContent>
          <dl className="grid grid-cols-1 gap-4 border-t border-slate-100 pt-4 sm:grid-cols-2 lg:grid-cols-4">
            <div className="space-y-1">
              <dt className="flex items-center gap-1.5 text-xs font-medium text-slate-500">
                <Hash className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                Slug
              </dt>
              <dd className="font-mono text-xs text-slate-900">{workspace.slug}</dd>
            </div>

            <div className="space-y-1">
              <dt className="flex items-center gap-1.5 text-xs font-medium text-slate-500">
                <Shield className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                Your role
              </dt>
              <dd>
                <WorkspaceRoleBadge role={workspace.role} />
              </dd>
            </div>

            <div className="space-y-1">
              <dt className="flex items-center gap-1.5 text-xs font-medium text-slate-500">
                <Calendar className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                Created
              </dt>
              <dd className="text-xs text-slate-900">{formatIsoDate(workspace.createdAt)}</dd>
            </div>

            <div className="space-y-1">
              <dt className="flex items-center gap-1.5 text-xs font-medium text-slate-500">
                <Calendar className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                Last updated
              </dt>
              <dd className="text-xs text-slate-900">{formatIsoDate(workspace.updatedAt)}</dd>
            </div>
          </dl>
        </CardContent>
      </Card>

      {/* Workspace members */}
      <Card>
        <CardHeader className="flex flex-row items-center justify-between space-y-0">
          <div className="space-y-1">
            <CardTitle>Members</CardTitle>
            <CardDescription>People who have access to this workspace.</CardDescription>
          </div>
          {membersQuery.data && (
            <Badge variant="outline">
              {membersQuery.data.length} {membersQuery.data.length === 1 ? 'member' : 'members'}
            </Badge>
          )}
        </CardHeader>
        <CardContent>
          {membersQuery.isLoading ? (
            <LoadingState label="Loading members..." className="py-8" />
          ) : membersQuery.isError ? (
            <div className="flex flex-col items-center justify-center gap-3 rounded-lg border border-rose-200/80 bg-rose-50/40 px-4 py-8 text-center">
              <AlertCircle className="h-5 w-5 text-rose-600" aria-hidden="true" />
              <div className="space-y-1">
                <p className="text-xs font-semibold text-slate-900">Unable to load members</p>
                <p className="text-xs text-slate-500">{membersErrorMessage}</p>
              </div>
              <Button
                variant="secondary"
                size="sm"
                onClick={() => void membersQuery.refetch()}
                isLoading={membersQuery.isFetching}
                disabled={membersQuery.isFetching}
              >
                <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                Retry
              </Button>
            </div>
          ) : !membersQuery.data || membersQuery.data.length === 0 ? (
            <EmptyState
              icon={Users}
              headingLevel="h3"
              title="No members found"
              description="No members are currently listed for this workspace."
            />
          ) : (
            <ul className="divide-y divide-slate-100 border-t border-slate-100">
              {membersQuery.data.map((member) => (
                <li
                  key={member.userId}
                  className="flex flex-col gap-2 py-3 sm:flex-row sm:items-center sm:justify-between"
                >
                  <div className="flex min-w-0 items-center gap-3">
                    <Avatar size="sm" fallback={getInitials(member.fullName)} />
                    <div className="min-w-0">
                      <p className="truncate text-sm font-medium text-slate-900">
                        {member.fullName}
                      </p>
                      <p className="truncate text-xs text-slate-500">{member.email}</p>
                    </div>
                  </div>
                  <div className="flex items-center gap-3 pl-10 sm:pl-0">
                    <WorkspaceRoleBadge role={member.role} />
                    <span className="text-xs text-slate-400">
                      Joined {formatIsoDate(member.joinedAt)}
                    </span>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </CardContent>
      </Card>
    </div>
  )
}
