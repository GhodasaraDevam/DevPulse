import { format } from 'date-fns'
import {
  AlertCircle,
  ArrowLeft,
  CheckCircle2,
  RefreshCw,
  ShieldAlert,
  Trash2,
  UserPlus,
  Users,
} from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { PageHeader } from '@/components/shared/page-header'
import {
  Avatar,
  Badge,
  Button,
  Card,
  CardContent,
  CardDescription,
  CardFooter,
  CardHeader,
  CardTitle,
  EmptyState,
  Input,
  LoadingState,
  Textarea,
} from '@/components/ui'
import { AddMemberDialog } from '@/features/workspace/components/add-member-dialog'
import { ConfirmDialog } from '@/features/workspace/components/confirm-dialog'
import { buttonVariants } from '@/components/ui/button-variants'
import { WorkspaceRoleBadge } from '@/features/workspace/components/workspace-role-badge'
import { useActiveWorkspace } from '@/features/workspace/hooks/use-active-workspace'
import {
  useDeleteWorkspaceMutation,
  useRemoveWorkspaceMemberMutation,
  useUpdateWorkspaceMemberQaRoleMutation,
  useUpdateWorkspaceMemberRoleMutation,
  useUpdateWorkspaceMutation,
  useWorkspaceMembersQuery,
} from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'
import { getInitials } from '@/lib/utils'
import type { NormalizedApiError } from '@/types/auth'
import type {
  QaRole,
  WorkspaceMemberResponse,
  WorkspaceResponse,
  WorkspaceRole,
} from '@/types/workspace'

interface EditFieldErrors {
  name?: string
  description?: string
}

function validateWorkspaceUpdate(name: string, description: string): EditFieldErrors {
  const errors: EditFieldErrors = {}
  const trimmedName = name.trim()

  if (!trimmedName) {
    errors.name = 'Workspace name is required'
  } else if (trimmedName.length < 2 || trimmedName.length > 150) {
    errors.name = 'Workspace name must be between 2 and 150 characters'
  }

  if (description.length > 2000) {
    errors.description = 'Description must not exceed 2000 characters'
  }

  return errors
}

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

interface WorkspaceDetailsFormProps {
  workspace: WorkspaceResponse
}

function WorkspaceDetailsForm({ workspace }: WorkspaceDetailsFormProps) {
  const updateWorkspace = useUpdateWorkspaceMutation(workspace.id)
  const isAdmin = workspace.role === 'ADMIN'

  const [name, setName] = useState(workspace.name)
  const [description, setDescription] = useState(workspace.description ?? '')
  const [fieldErrors, setFieldErrors] = useState<EditFieldErrors>({})
  const [serverError, setServerError] = useState<string | null>(null)
  const [saveSuccess, setSaveSuccess] = useState(false)

  const hasChanges =
    name.trim() !== workspace.name || description.trim() !== (workspace.description ?? '')

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!isAdmin || updateWorkspace.isPending) return

    const validationErrors = validateWorkspaceUpdate(name, description)
    if (Object.keys(validationErrors).length > 0) {
      setFieldErrors(validationErrors)
      setServerError(null)
      setSaveSuccess(false)
      return
    }

    setFieldErrors({})
    setServerError(null)
    setSaveSuccess(false)

    const trimmedDescription = description.trim()

    try {
      const updated = await updateWorkspace.mutateAsync({
        name: name.trim(),
        description: trimmedDescription || null,
      })
      setName(updated.name)
      setDescription(updated.description ?? '')
      setSaveSuccess(true)
    } catch (error) {
      const normalized = normalizeApiError(error)
      if (Object.keys(normalized.fieldErrors).length > 0) {
        setFieldErrors({
          name: normalized.fieldErrors.name,
          description: normalized.fieldErrors.description,
        })
      }
      setServerError(normalized.message)
    }
  }

  return (
    <Card>
      <CardHeader>
        <div className="flex items-center justify-between gap-2">
          <div className="space-y-1">
            <CardTitle>General Settings</CardTitle>
            <CardDescription>
              {isAdmin
                ? 'Update your workspace name and description. Changing the name updates the workspace slug automatically.'
                : 'Workspace details are read-only for your current role.'}
            </CardDescription>
          </div>
          <WorkspaceRoleBadge role={workspace.role} />
        </div>
      </CardHeader>

      {isAdmin ? (
        <form onSubmit={handleSubmit} noValidate>
          <CardContent className="space-y-4">
            {serverError && (
              <div
                role="alert"
                className="flex items-start gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700"
              >
                <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                <span>{serverError}</span>
              </div>
            )}

            {saveSuccess && (
              <div
                role="status"
                className="flex items-center gap-2 rounded-md border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs text-emerald-700"
              >
                <CheckCircle2 className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                <span>Workspace details updated.</span>
              </div>
            )}

            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
              <div className="space-y-1.5">
                <label
                  htmlFor="settings-workspace-name"
                  className="block text-xs font-medium text-slate-700"
                >
                  Workspace name
                </label>
                <Input
                  id="settings-workspace-name"
                  type="text"
                  value={name}
                  onChange={(e) => {
                    setName(e.target.value)
                    setSaveSuccess(false)
                  }}
                  error={fieldErrors.name}
                  disabled={updateWorkspace.isPending}
                />
              </div>

              <div className="space-y-1.5">
                <label
                  htmlFor="settings-workspace-slug"
                  className="block text-xs font-medium text-slate-700"
                >
                  Slug <span className="font-normal text-slate-400">(read-only)</span>
                </label>
                <Input
                  id="settings-workspace-slug"
                  type="text"
                  value={workspace.slug}
                  readOnly
                  disabled
                  className="font-mono text-xs"
                />
              </div>
            </div>

            <div className="space-y-1.5">
              <label
                htmlFor="settings-workspace-description"
                className="block text-xs font-medium text-slate-700"
              >
                Description <span className="font-normal text-slate-400">(optional)</span>
              </label>
              <Textarea
                id="settings-workspace-description"
                value={description}
                onChange={(e) => {
                  setDescription(e.target.value)
                  setSaveSuccess(false)
                }}
                error={fieldErrors.description}
                disabled={updateWorkspace.isPending}
                placeholder="Briefly describe what this workspace owns..."
              />
            </div>
          </CardContent>

          <CardFooter className="justify-end">
            <Button
              type="submit"
              isLoading={updateWorkspace.isPending}
              disabled={updateWorkspace.isPending || !hasChanges}
            >
              {updateWorkspace.isPending ? 'Saving...' : 'Save changes'}
            </Button>
          </CardFooter>
        </form>
      ) : (
        <CardContent className="space-y-4">
          <div className="flex items-start gap-2 rounded-md border border-slate-200 bg-slate-50 px-3 py-2 text-xs text-slate-600">
            <ShieldAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-slate-400" aria-hidden="true" />
            <span>Only workspace admins can edit settings, manage members, or delete this workspace.</span>
          </div>

          <dl className="grid grid-cols-1 gap-4 border-t border-slate-100 pt-4 sm:grid-cols-2">
            <div className="space-y-1">
              <dt className="text-xs font-medium text-slate-500">Workspace name</dt>
              <dd className="text-sm font-medium text-slate-900">{workspace.name}</dd>
            </div>
            <div className="space-y-1">
              <dt className="text-xs font-medium text-slate-500">Slug</dt>
              <dd className="font-mono text-xs text-slate-900">{workspace.slug}</dd>
            </div>
            <div className="space-y-1 sm:col-span-2">
              <dt className="text-xs font-medium text-slate-500">Description</dt>
              <dd className="text-xs text-slate-700">
                {workspace.description || 'No description provided.'}
              </dd>
            </div>
          </dl>
        </CardContent>
      )}
    </Card>
  )
}

export function WorkspaceSettingsPage() {
  const navigate = useNavigate()
  const { workspaceId, workspace, isLoading, isFetching, isError, error, refetch } =
    useActiveWorkspace()

  const membersQuery = useWorkspaceMembersQuery(workspaceId ?? undefined, Boolean(workspace))
  const updateMemberRole = useUpdateWorkspaceMemberRoleMutation(workspaceId ?? '')
  const updateMemberQaRole = useUpdateWorkspaceMemberQaRoleMutation(workspaceId ?? '')
  const removeMember = useRemoveWorkspaceMemberMutation(workspaceId ?? '')
  const deleteWorkspace = useDeleteWorkspaceMutation(workspaceId ?? '')

  const [isAddMemberOpen, setIsAddMemberOpen] = useState(false)
  const [pendingRoleChange, setPendingRoleChange] = useState<{
    member: WorkspaceMemberResponse
    nextRole: WorkspaceRole
  } | null>(null)
  const [roleChangeError, setRoleChangeError] = useState<string | null>(null)

  const [pendingRemoval, setPendingRemoval] = useState<WorkspaceMemberResponse | null>(null)
  const [removalError, setRemovalError] = useState<string | null>(null)

  const [isDeleteOpen, setIsDeleteOpen] = useState(false)
  const [deleteError, setDeleteError] = useState<string | null>(null)

  if (isLoading) {
    return <LoadingState label="Loading workspace settings..." />
  }

  if (isError || !workspace) {
    const { title, description } = getWorkspaceErrorCopy(error)
    return (
      <div className="space-y-6">
        <PageHeader
          title="Workspace Settings"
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

  const isAdmin = workspace.role === 'ADMIN'
  const membersErrorMessage = membersQuery.isError
    ? normalizeApiError(membersQuery.error).message
    : null

  const handleConfirmRoleChange = async () => {
    if (!pendingRoleChange || updateMemberRole.isPending) return
    setRoleChangeError(null)
    try {
      await updateMemberRole.mutateAsync({
        userId: pendingRoleChange.member.userId,
        payload: { role: pendingRoleChange.nextRole },
      })
      setPendingRoleChange(null)
    } catch (err) {
      setRoleChangeError(normalizeApiError(err).message)
    }
  }

  const handleConfirmRemoval = async () => {
    if (!pendingRemoval || removeMember.isPending) return
    setRemovalError(null)
    try {
      await removeMember.mutateAsync(pendingRemoval.userId)
      setPendingRemoval(null)
    } catch (err) {
      setRemovalError(normalizeApiError(err).message)
    }
  }

  const handleConfirmDeleteWorkspace = async () => {
    if (deleteWorkspace.isPending) return
    setDeleteError(null)
    try {
      await deleteWorkspace.mutateAsync()
      setIsDeleteOpen(false)
      navigate('/workspaces', { replace: true })
    } catch (err) {
      setDeleteError(normalizeApiError(err).message)
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Workspace Settings"
        description={`Manage configuration and membership for ${workspace.name}.`}
        actions={
          <Link
            to={`/workspaces/${workspace.id}/overview`}
            className={buttonVariants({ variant: 'secondary', size: 'sm' })}
          >
            <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
            Back to overview
          </Link>
        }
      />

      {/* General settings — keyed by workspace.id + updatedAt so form syncs cleanly on workspace switch or save */}
      <WorkspaceDetailsForm
        key={`${workspace.id}-${workspace.updatedAt}`}
        workspace={workspace}
      />

      {/* Member administration */}
      <Card>
        <CardHeader className="flex flex-col gap-3 space-y-0 sm:flex-row sm:items-center sm:justify-between">
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <CardTitle>Members</CardTitle>
              {membersQuery.data && (
                <Badge variant="outline">
                  {membersQuery.data.length} {membersQuery.data.length === 1 ? 'member' : 'members'}
                </Badge>
              )}
            </div>
            <CardDescription>
              {isAdmin
                ? 'Add registered users, update roles, or remove workspace members.'
                : 'View current members of this workspace.'}
            </CardDescription>
          </div>

          {isAdmin && (
            <Button size="sm" onClick={() => setIsAddMemberOpen(true)}>
              <UserPlus className="h-3.5 w-3.5" aria-hidden="true" />
              Add member
            </Button>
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
                  className="flex flex-col gap-3 py-3 sm:flex-row sm:items-center sm:justify-between"
                >
                  <div className="flex min-w-0 items-center gap-3">
                    <Avatar size="sm" fallback={getInitials(member.fullName)} />
                    <div className="min-w-0">
                      <p className="truncate text-sm font-medium text-slate-900">
                        {member.fullName}
                      </p>
                      <p className="truncate text-xs text-slate-500">
                        {member.email} · Joined {formatIsoDate(member.joinedAt)}
                      </p>
                    </div>
                  </div>

                  <div className="flex items-center gap-2 pl-10 sm:pl-0">
                    {isAdmin ? (
                      <>
                        <label htmlFor={`qa-role-select-${member.userId}`} className="sr-only">
                          QA role for {member.fullName}
                        </label>
                        {member.role === 'ADMIN' ? (
                          <Badge variant="brand" title="Workspace ADMIN grants implicit QA Admin permissions">
                            QA: ADMIN (implicit)
                          </Badge>
                        ) : (
                          <select
                            id={`qa-role-select-${member.userId}`}
                            value={member.qaRole ?? 'NONE'}
                            disabled={updateMemberQaRole.isPending}
                            onChange={(e) => {
                              const nextQaRole = e.target.value as QaRole
                              if (nextQaRole === member.qaRole) return
                              setRoleChangeError(null)
                              updateMemberQaRole.mutate(
                                { userId: member.userId, payload: { qaRole: nextQaRole } },
                                {
                                  onError: (err) => {
                                    setRoleChangeError(normalizeApiError(err).message)
                                  },
                                },
                              )
                            }}
                            className="h-8 rounded-md border border-slate-200 bg-white px-2.5 text-xs font-medium text-slate-700 shadow-xs transition-colors focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20"
                          >
                            <option value="NONE">QA: NONE</option>
                            <option value="QA">QA: QA</option>
                            <option value="QA_LEAD">QA: QA_LEAD</option>
                            <option value="DEVELOPER">QA: DEVELOPER</option>
                            <option value="PROJECT_MANAGER">QA: PROJECT_MANAGER</option>
                          </select>
                        )}

                        <label htmlFor={`role-select-${member.userId}`} className="sr-only">
                          Role for {member.fullName}
                        </label>
                        <select
                          id={`role-select-${member.userId}`}
                          value={member.role}
                          onChange={(e) => {
                            const nextRole = e.target.value as WorkspaceRole
                            if (nextRole === member.role) return
                            setRoleChangeError(null)
                            setPendingRoleChange({ member, nextRole })
                          }}
                          className="h-8 rounded-md border border-slate-200 bg-white px-2.5 text-xs font-medium text-slate-700 shadow-xs transition-colors focus-visible:border-indigo-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500/20"
                        >
                          <option value="ADMIN">ADMIN</option>
                          <option value="MAINTAINER">MAINTAINER</option>
                          <option value="MEMBER">MEMBER</option>
                        </select>

                        <Button
                          type="button"
                          variant="ghost"
                          size="icon"
                          aria-label={`Remove ${member.fullName}`}
                          onClick={() => {
                            setRemovalError(null)
                            setPendingRemoval(member)
                          }}
                          className="h-8 w-8 text-slate-400 hover:bg-rose-50 hover:text-rose-600"
                        >
                          <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                        </Button>
                      </>
                    ) : (
                      <div className="flex flex-wrap items-center gap-1.5">
                        <WorkspaceRoleBadge role={member.role} />
                        <Badge variant={member.effectiveQaRole === 'ADMIN' ? 'brand' : 'outline'}>
                          QA: {member.effectiveQaRole ?? member.qaRole ?? 'NONE'}
                        </Badge>
                      </div>
                    )}
                  </div>
                </li>
              ))}
            </ul>
          )}
        </CardContent>
      </Card>

      {/* Danger zone — ADMIN only */}
      {isAdmin && (
        <Card className="border-rose-200/80">
          <CardHeader>
            <CardTitle className="text-rose-700">Danger Zone</CardTitle>
            <CardDescription>
              Permanently delete this workspace and all associated projects, issues, and sprints.
            </CardDescription>
          </CardHeader>
          <CardContent className="flex flex-col items-start justify-between gap-4 border-t border-rose-100 pt-4 sm:flex-row sm:items-center">
            <div className="space-y-0.5">
              <p className="text-sm font-medium text-slate-900">Delete this workspace</p>
              <p className="text-xs text-slate-500">
                This action cannot be undone. Workspace{' '}
                <span className="font-medium text-slate-700">{workspace.name}</span> will be
                permanently removed.
              </p>
            </div>
            <Button
              type="button"
              variant="danger"
              size="sm"
              onClick={() => {
                setDeleteError(null)
                setIsDeleteOpen(true)
              }}
            >
              <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
              Delete workspace
            </Button>
          </CardContent>
        </Card>
      )}

      {/* Dialogs */}
      {isAdmin && (
        <>
          <AddMemberDialog
            workspaceId={workspace.id}
            open={isAddMemberOpen}
            onOpenChange={setIsAddMemberOpen}
          />

          <ConfirmDialog
            open={Boolean(pendingRoleChange)}
            onOpenChange={(open) => {
              if (!open) {
                setPendingRoleChange(null)
                setRoleChangeError(null)
              }
            }}
            title="Change member role"
            description={
              pendingRoleChange
                ? `Change ${pendingRoleChange.member.fullName} (${pendingRoleChange.member.email}) from ${pendingRoleChange.member.role} to ${pendingRoleChange.nextRole}?`
                : ''
            }
            confirmLabel="Confirm role change"
            isPending={updateMemberRole.isPending}
            errorMessage={roleChangeError}
            onConfirm={handleConfirmRoleChange}
          />

          <ConfirmDialog
            open={Boolean(pendingRemoval)}
            onOpenChange={(open) => {
              if (!open) {
                setPendingRemoval(null)
                setRemovalError(null)
              }
            }}
            title="Remove workspace member"
            description={
              pendingRemoval
                ? `Remove ${pendingRemoval.fullName} (${pendingRemoval.email}) from ${workspace.name}? They will lose access to this workspace.`
                : ''
            }
            confirmLabel="Remove member"
            confirmVariant="danger"
            isPending={removeMember.isPending}
            errorMessage={removalError}
            onConfirm={handleConfirmRemoval}
          />

          <ConfirmDialog
            open={isDeleteOpen}
            onOpenChange={(open) => {
              if (!open) {
                setIsDeleteOpen(false)
                setDeleteError(null)
              }
            }}
            title="Delete workspace"
            description={`This will permanently delete "${workspace.name}" (${workspace.slug}) and all of its data.`}
            confirmLabel="Delete workspace"
            confirmVariant="danger"
            isPending={deleteWorkspace.isPending}
            errorMessage={deleteError}
            requiredText={workspace.name}
            requiredTextLabel={`Type "${workspace.name}" to confirm deletion`}
            onConfirm={handleConfirmDeleteWorkspace}
          />
        </>
      )}
    </div>
  )
}
