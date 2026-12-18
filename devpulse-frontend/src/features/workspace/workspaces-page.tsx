import { AlertCircle, ArrowRight, Building2, Plus, RefreshCw } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { PageHeader } from '@/components/shared/page-header'
import {
  Button,
  Card,
  CardContent,
  CardDescription,
  CardFooter,
  CardHeader,
  CardTitle,
  EmptyState,
  LoadingState,
} from '@/components/ui'
import { CreateWorkspaceDialog } from '@/features/workspace/components/create-workspace-dialog'
import { WorkspaceRoleBadge } from '@/features/workspace/components/workspace-role-badge'
import { useWorkspacesQuery } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'

export function WorkspacesPage() {
  const [isCreateOpen, setIsCreateOpen] = useState(false)
  const { data: workspaces, isLoading, isError, error, refetch, isFetching } = useWorkspacesQuery()

  const errorMessage = isError ? normalizeApiError(error).message : null

  return (
    <div className="space-y-6">
      <PageHeader
        title="Workspaces"
        description="Select or create an engineering workspace to collaborate with your team."
        actions={
          <Button onClick={() => setIsCreateOpen(true)}>
            <Plus className="h-4 w-4" aria-hidden="true" />
            New workspace
          </Button>
        }
      />

      {isLoading ? (
        <LoadingState label="Loading workspaces..." />
      ) : isError ? (
        <Card className="border-rose-200/80">
          <CardContent className="flex flex-col items-center justify-center gap-3 py-10 text-center">
            <div className="flex h-10 w-10 items-center justify-center rounded-lg border border-rose-200 bg-rose-50 text-rose-600">
              <AlertCircle className="h-5 w-5" aria-hidden="true" />
            </div>
            <div className="space-y-1">
              <h2 className="text-sm font-semibold text-slate-900">Unable to load workspaces</h2>
              <p className="max-w-md text-xs text-slate-500">{errorMessage}</p>
            </div>
            <Button
              variant="secondary"
              size="sm"
              onClick={() => void refetch()}
              isLoading={isFetching}
              disabled={isFetching}
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Retry
            </Button>
          </CardContent>
        </Card>
      ) : !workspaces || workspaces.length === 0 ? (
        <EmptyState
          icon={Building2}
          title="No workspaces yet"
          description="Create your first engineering workspace to organize projects, issues, and sprints."
          action={
            <Button onClick={() => setIsCreateOpen(true)}>
              <Plus className="h-4 w-4" aria-hidden="true" />
              New workspace
            </Button>
          }
        />
      ) : (
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {workspaces.map((workspace) => (
            <Link
              key={workspace.id}
              to={`/workspaces/${workspace.id}/overview`}
              className="group block rounded-lg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500"
            >
              <Card className="flex h-full flex-col transition-all group-hover:border-indigo-300/80 group-hover:shadow-sm">
                <CardHeader className="pb-3">
                  <div className="flex items-start justify-between gap-2">
                    <CardTitle className="truncate text-sm group-hover:text-indigo-700">
                      {workspace.name}
                    </CardTitle>
                    <WorkspaceRoleBadge role={workspace.role} className="shrink-0" />
                  </div>
                  <CardDescription className="truncate font-mono text-[11px]">
                    {workspace.slug}
                  </CardDescription>
                </CardHeader>
                <CardContent className="flex-1 pb-4">
                  <p className="line-clamp-2 text-xs leading-relaxed text-slate-600">
                    {workspace.description || 'No description provided.'}
                  </p>
                </CardContent>
                <CardFooter className="justify-between text-xs font-medium text-slate-500 group-hover:text-indigo-600">
                  <span>Open workspace</span>
                  <ArrowRight
                    className="h-3.5 w-3.5 transition-transform group-hover:translate-x-0.5"
                    aria-hidden="true"
                  />
                </CardFooter>
              </Card>
            </Link>
          ))}
        </div>
      )}

      <CreateWorkspaceDialog open={isCreateOpen} onOpenChange={setIsCreateOpen} />
    </div>
  )
}
