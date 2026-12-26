import { useMemo, useState, type FormEvent } from 'react'
import { Link, useParams } from 'react-router-dom'
import {
  AlertCircle,
  Archive,
  ArrowLeft,
  Download,
  Lock,
  Paperclip,
  RefreshCw,
  RotateCcw,
  Trash2,
} from 'lucide-react'
import { useQueryClient } from '@tanstack/react-query'
import {
  Badge,
  Button,
  Card,
  CardContent,
  CardHeader,
  CardTitle,
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  Input,
  LoadingState,
  Textarea,
} from '@/components/ui'
import { useAuth } from '@/features/auth/hooks/use-auth'
import { ConfirmDialog } from '@/features/workspace/components/confirm-dialog'
import { useActiveWorkspace } from '@/features/workspace/hooks/use-active-workspace'
import { useWorkspaceMembersQuery } from '@/features/workspace/hooks/use-workspaces'
import { normalizeApiError } from '@/lib/api-error'
import { defectApi } from './api/defect-api'
import {
  useArchiveDefectMutation,
  useAssignDefectMutation,
  useDefectActivitiesQuery,
  useDefectAttachmentsQuery,
  useDefectCommentsQuery,
  useDefectDetailQuery,
  useDefectLinkMutations,
  useDefectLinksQuery,
  useTransitionDefectMutation,
  useUpdateDefectMutation,
} from './hooks/use-defects'
import { defectKeys } from './lib/defect-query-keys'
import {
  canSeeInternalQaComments,
  getPermittedTransitions,
  type PermittedTransitionOption,
} from './lib/defect-transitions'
import {
  DefectPriorityBadge,
  DefectSeverityBadge,
  DefectStatusBadge,
} from './components/defect-badges'
import type {
  DefectLinkType,
  DefectPriority,
  DefectProposedResolutionType,
  DefectSeverity,
  EvidenceCategory,
} from '@/types/defect'
import type { EffectiveQaRole } from '@/types/workspace'

const EVIDENCE_CATEGORIES: EvidenceCategory[] = [
  'REPRO_EVIDENCE',
  'FIX_EVIDENCE',
  'VERIFICATION_EVIDENCE',
  'LOG_FILE',
  'OTHER',
]

export function DefectDetailPage() {
  const { defectId } = useParams<{ defectId: string }>()
  const qc = useQueryClient()
  const { user } = useAuth()
  const { workspaceId, workspace } = useActiveWorkspace()
  const membersQuery = useWorkspaceMembersQuery(workspaceId ?? undefined, Boolean(workspaceId))
  const defectQuery = useDefectDetailQuery(workspaceId ?? undefined, defectId)
  const defect = defectQuery.data
  const projectId = defect?.projectId

  const linksQuery = useDefectLinksQuery(workspaceId ?? undefined, projectId, defectId)
  const commentsQuery = useDefectCommentsQuery(workspaceId ?? undefined, projectId, defectId, 0)
  const [attCategory, setAttCategory] = useState<EvidenceCategory | 'ALL'>('ALL')
  const attachmentsQuery = useDefectAttachmentsQuery(
    workspaceId ?? undefined, projectId, defectId, attCategory, 0,
  )
  const activitiesQuery = useDefectActivitiesQuery(
    workspaceId ?? undefined, projectId, defectId, { page: 0 },
  )

  const updateMutation = useUpdateDefectMutation(workspaceId ?? '', projectId ?? '', defectId ?? '')
  const assignMutation = useAssignDefectMutation(workspaceId ?? '', projectId ?? '', defectId ?? '')
  const transitionMutation = useTransitionDefectMutation(workspaceId ?? '', projectId ?? '', defectId ?? '')
  const archiveMutation = useArchiveDefectMutation(workspaceId ?? '', projectId ?? '', defectId ?? '')
  const { createLink, deleteLink } = useDefectLinkMutations(workspaceId ?? '', projectId ?? '', defectId ?? '')

  const [actionError, setActionError] = useState<string | null>(null)
  const [versionConflict, setVersionConflict] = useState(false)
  const [pendingTransition, setPendingTransition] = useState<PermittedTransitionOption | null>(null)
  const [txReason, setTxReason] = useState('')
  const [txResolutionNotes, setTxResolutionNotes] = useState('')
  const [txFixedInBuild, setTxFixedInBuild] = useState('')
  const [txProposed, setTxProposed] = useState<DefectProposedResolutionType>('CANNOT_REPRODUCE')
  const [txDuplicateId, setTxDuplicateId] = useState('')
  const [txAssigneeId, setTxAssigneeId] = useState('')

  const [commentText, setCommentText] = useState('')
  const [commentInternal, setCommentInternal] = useState(false)
  const [uploadCategory, setUploadCategory] = useState<EvidenceCategory>('REPRO_EVIDENCE')
  const [linkTargetId, setLinkTargetId] = useState('')
  const [linkType, setLinkType] = useState<DefectLinkType>('RELATED_TO')
  const [archiveDialogOpen, setArchiveDialogOpen] = useState(false)
  const [archiveReason, setArchiveReason] = useState('')

  const currentMember = useMemo(
    () => membersQuery.data?.find((m) => m.userId === user?.id),
    [membersQuery.data, user?.id],
  )
  const effectiveRole: EffectiveQaRole =
    workspace?.role === 'ADMIN' ? 'ADMIN' : currentMember?.effectiveQaRole ?? 'NONE'
  const isAdmin = effectiveRole === 'ADMIN'
  const canQaInternal = canSeeInternalQaComments(effectiveRole)

  const handleError = (err: unknown) => {
    const normalized = normalizeApiError(err)
    if (normalized.status === 409 && normalized.code === 'version_conflict') {
      setVersionConflict(true)
    }
    setActionError(normalized.message)
  }

  if (defectQuery.isLoading) {
    return <div className="p-8"><LoadingState label="Loading defect record..." /></div>
  }

  if (defectQuery.isError || !defect || !workspaceId || !projectId || !defectId) {
    return (
      <Card>
        <CardContent className="flex flex-col items-center gap-3 py-10 text-center">
          <AlertCircle className="h-6 w-6 text-rose-500" aria-hidden="true" />
          <p className="text-sm text-slate-700">
            {defectQuery.isError ? normalizeApiError(defectQuery.error).message : 'Defect not found'}
          </p>
          <Link to={`/workspaces/${workspaceId}/defects`} className="text-xs font-medium text-indigo-600 hover:underline">
            Back to Bug Register
          </Link>
        </CardContent>
      </Card>
    )
  }

  const { options: transitionOptions, blockedReasons } = getPermittedTransitions(
    defect,
    effectiveRole,
    user?.id,
  )

  const memberName = (id: string | null) =>
    id ? membersQuery.data?.find((m) => m.userId === id)?.fullName ?? id.slice(0, 8) : 'Unassigned'

  const handleTransitionSubmit = async (e: FormEvent) => {
    e.preventDefault()
    if (!pendingTransition) return
    setActionError(null)
    try {
      await transitionMutation.mutateAsync({
        version: defect.version,
        targetStatus: pendingTransition.target,
        reason: txReason.trim() || undefined,
        resolutionNotes: txResolutionNotes.trim() || undefined,
        fixedInBuild: txFixedInBuild.trim() || undefined,
        proposedResolutionType: pendingTransition.requiresProposedResolution ? txProposed : undefined,
        duplicateOfDefectId: pendingTransition.requiresDuplicateTarget ? txDuplicateId.trim() : undefined,
        assigneeId: pendingTransition.requiresAssignee ? txAssigneeId || undefined : undefined,
      })
      setPendingTransition(null)
      setTxReason('')
      setTxResolutionNotes('')
      setTxFixedInBuild('')
      setTxDuplicateId('')
      setTxAssigneeId('')
      setVersionConflict(false)
    } catch (err) {
      handleError(err)
    }
  }

  const handleAddComment = async (e: FormEvent) => {
    e.preventDefault()
    if (!commentText.trim()) return
    setActionError(null)
    try {
      await defectApi.createComment(workspaceId, projectId, defectId, commentText.trim(), commentInternal)
      setCommentText('')
      setCommentInternal(false)
      await qc.invalidateQueries({ queryKey: defectKeys.comments(workspaceId, defectId, 0) })
      await qc.invalidateQueries({ queryKey: ['defects', workspaceId, 'activities', defectId] })
    } catch (err) {
      handleError(err)
    }
  }

  const handleUploadFile = async (file: File | undefined) => {
    if (!file) return
    setActionError(null)
    try {
      await defectApi.uploadAttachment(workspaceId, projectId, defectId, file, uploadCategory)
      await qc.invalidateQueries({ queryKey: ['defects', workspaceId, 'attachments', defectId] })
      await qc.invalidateQueries({ queryKey: ['defects', workspaceId, 'activities', defectId] })
    } catch (err) {
      handleError(err)
    }
  }

  const handleDownload = async (attachmentId: string, filename: string) => {
    try {
      const blob = await defectApi.downloadAttachment(workspaceId, projectId, defectId, attachmentId)
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = filename
      a.click()
      URL.revokeObjectURL(url)
    } catch (err) {
      handleError(err)
    }
  }

  const handleArchiveToggle = async () => {
    setActionError(null)
    try {
      await archiveMutation.mutateAsync({
        restore: defect.archived,
        payload: { version: defect.version, reason: archiveReason.trim() || undefined },
      })
      setArchiveDialogOpen(false)
      setArchiveReason('')
    } catch (err) {
      handleError(err)
    }
  }

  const canAssignDev =
    !defect.archived && (isAdmin || effectiveRole === 'QA_LEAD' || effectiveRole === 'PROJECT_MANAGER')
  const canAssignQa = !defect.archived && (isAdmin || effectiveRole === 'QA_LEAD')
  const canMutateSeverity = !defect.archived && (isAdmin || effectiveRole === 'QA_LEAD')
  const canMutatePriority =
    !defect.archived && (isAdmin || effectiveRole === 'QA_LEAD' || effectiveRole === 'PROJECT_MANAGER')

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="space-y-1">
          <Link
            to={`/workspaces/${workspaceId}/defects`}
            className="inline-flex items-center gap-1 text-xs text-slate-500 hover:text-indigo-600"
          >
            <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
            Back to Bug Register
          </Link>
          <div className="flex flex-wrap items-center gap-2">
            <span className="font-mono text-sm font-semibold text-indigo-700">{defect.defectKey}</span>
            <h1 className="text-lg font-semibold text-slate-900">{defect.title}</h1>
            <DefectStatusBadge status={defect.status} />
            <DefectSeverityBadge severity={defect.severity} />
            <DefectPriorityBadge priority={defect.priority} />
            {defect.archived && <Badge variant="outline">Archived</Badge>}
            <span className="font-mono text-[11px] text-slate-400">v{defect.version}</span>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <Button type="button" variant="outline" size="sm" onClick={() => void defectQuery.refetch()}>
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            Refresh
          </Button>
          {isAdmin && (
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => setArchiveDialogOpen(true)}
            >
              {defect.archived ? (
                <><RotateCcw className="h-3.5 w-3.5" aria-hidden="true" /> Restore</>
              ) : (
                <><Archive className="h-3.5 w-3.5" aria-hidden="true" /> Archive</>
              )}
            </Button>
          )}
        </div>
      </div>

      {actionError && (
        <div role="alert" className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
          <span>{actionError}</span>
          {versionConflict && (
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => {
                setVersionConflict(false)
                setActionError(null)
                void defectQuery.refetch()
              }}
            >
              Reload Latest Version
            </Button>
          )}
        </div>
      )}

      {defect.status === 'PENDING_QA_REVIEW' && (
        <div className="rounded-md border border-amber-200 bg-amber-50 p-3 text-xs text-amber-900">
          <p className="font-semibold">
            Pending QA Review — Proposed: {defect.proposedResolutionType}
          </p>
          <p className="mt-1">{defect.resolutionNotes}</p>
        </div>
      )}

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-[1fr_320px]">
        {/* Left column */}
        <div className="space-y-4">
          {/* Lifecycle transitions */}
          <Card>
            <CardHeader>
              <CardTitle className="text-sm">Workflow Actions</CardTitle>
            </CardHeader>
            <CardContent className="space-y-3">
              {transitionOptions.length > 0 ? (
                <div className="flex flex-wrap gap-2">
                  {transitionOptions.map((opt) => (
                    <Button
                      key={opt.target}
                      type="button"
                      size="sm"
                      variant={opt.target === 'VERIFIED' || opt.target === 'CLOSED' ? 'primary' : 'outline'}
                      onClick={() => {
                        setActionError(null)
                        setPendingTransition(opt)
                      }}
                    >
                      {opt.label}
                    </Button>
                  ))}
                </div>
              ) : (
                <p className="text-xs text-slate-500">No workflow transitions available for your role in this state.</p>
              )}
              {blockedReasons.length > 0 && (
                <ul className="space-y-1 text-[11px] text-slate-500">
                  {blockedReasons.map((reason) => (
                    <li key={reason} className="flex items-start gap-1.5">
                      <Lock className="mt-0.5 h-3 w-3 shrink-0" aria-hidden="true" />
                      <span>{reason}</span>
                    </li>
                  ))}
                </ul>
              )}
            </CardContent>
          </Card>

          {/* Reproduction Details */}
          <Card>
            <CardHeader>
              <CardTitle className="text-sm">Reproduction Details</CardTitle>
            </CardHeader>
            <CardContent className="space-y-3 text-xs">
              <div>
                <h3 className="font-semibold text-slate-700">Steps to Reproduce</h3>
                <p className="mt-1 whitespace-pre-wrap text-slate-600">{defect.stepsToReproduce}</p>
              </div>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div>
                  <h3 className="font-semibold text-slate-700">Expected Result</h3>
                  <p className="mt-1 whitespace-pre-wrap text-slate-600">{defect.expectedResult}</p>
                </div>
                <div>
                  <h3 className="font-semibold text-slate-700">Actual Result</h3>
                  <p className="mt-1 whitespace-pre-wrap text-slate-600">{defect.actualResult}</p>
                </div>
              </div>
              {defect.resolutionNotes && (
                <div className="rounded border border-slate-200 bg-slate-50 p-2.5">
                  <h3 className="font-semibold text-slate-700">
                    Resolution Notes {defect.resolutionType ? `(${defect.resolutionType})` : ''}
                  </h3>
                  <p className="mt-1 whitespace-pre-wrap text-slate-600">{defect.resolutionNotes}</p>
                </div>
              )}
            </CardContent>
          </Card>

          {/* Evidence Attachments */}
          <Card>
            <CardHeader className="flex flex-row items-center justify-between space-y-0">
              <CardTitle className="flex items-center gap-1.5 text-sm">
                <Paperclip className="h-4 w-4" aria-hidden="true" />
                Evidence Attachments
              </CardTitle>
              <select
                aria-label="Filter evidence category"
                value={attCategory}
                onChange={(e) => setAttCategory(e.target.value as EvidenceCategory | 'ALL')}
                className="h-7 rounded border border-slate-200 bg-white px-2 text-xs"
              >
                <option value="ALL">All categories</option>
                {EVIDENCE_CATEGORIES.map((c) => <option key={c} value={c}>{c}</option>)}
              </select>
            </CardHeader>
            <CardContent className="space-y-3 text-xs">
              {!defect.archived && effectiveRole !== 'NONE' && (
                <div className="flex flex-wrap items-center gap-2">
                  <select
                    aria-label="Upload evidence category"
                    value={uploadCategory}
                    onChange={(e) => setUploadCategory(e.target.value as EvidenceCategory)}
                    className="h-8 rounded border border-slate-200 bg-white px-2 text-xs"
                  >
                    {EVIDENCE_CATEGORIES.map((c) => <option key={c} value={c}>{c}</option>)}
                  </select>
                  <input
                    type="file"
                    aria-label="Upload evidence file"
                    onChange={(e) => void handleUploadFile(e.target.files?.[0])}
                    className="text-xs"
                  />
                </div>
              )}
              {attachmentsQuery.data?.content.length ? (
                <ul className="divide-y divide-slate-100">
                  {attachmentsQuery.data.content.map((att) => (
                    <li key={att.id} className="flex items-center justify-between gap-2 py-2">
                      <div className="min-w-0">
                        <p className="truncate font-medium text-slate-800">{att.originalFilename}</p>
                        <p className="text-[11px] text-slate-500">
                          {att.evidenceCategory} · {Math.round(att.fileSize / 1024)} KB · {att.uploadedByNameSnapshot}
                        </p>
                      </div>
                      <div className="flex items-center gap-1">
                        <Button
                          type="button"
                          variant="ghost"
                          size="icon"
                          aria-label={`Download ${att.originalFilename}`}
                          onClick={() => void handleDownload(att.id, att.originalFilename)}
                        >
                          <Download className="h-3.5 w-3.5" aria-hidden="true" />
                        </Button>
                        {!defect.archived && (att.uploadedById === user?.id || isAdmin) && (
                          <Button
                            type="button"
                            variant="ghost"
                            size="icon"
                            aria-label={`Delete ${att.originalFilename}`}
                            onClick={() => {
                              void defectApi
                                .deleteAttachment(workspaceId, projectId, defectId, att.id)
                                .then(() => qc.invalidateQueries({ queryKey: ['defects', workspaceId, 'attachments', defectId] }))
                                .catch(handleError)
                            }}
                          >
                            <Trash2 className="h-3.5 w-3.5 text-rose-500" aria-hidden="true" />
                          </Button>
                        )}
                      </div>
                    </li>
                  ))}
                </ul>
              ) : (
                <p className="text-slate-500">No evidence uploaded yet.</p>
              )}
            </CardContent>
          </Card>

          {/* Comments */}
          <Card>
            <CardHeader>
              <CardTitle className="text-sm">Comments</CardTitle>
            </CardHeader>
            <CardContent className="space-y-3 text-xs">
              {!defect.archived && effectiveRole !== 'NONE' && (
                <form onSubmit={handleAddComment} className="space-y-2">
                  <Textarea
                    aria-label="New comment"
                    value={commentText}
                    onChange={(e) => setCommentText(e.target.value)}
                    placeholder="Add a comment or verification note..."
                    rows={2}
                  />
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    {canQaInternal ? (
                      <label className="flex items-center gap-1.5 text-slate-600">
                        <input
                          type="checkbox"
                          checked={commentInternal}
                          onChange={(e) => setCommentInternal(e.target.checked)}
                        />
                        Internal QA-only comment
                      </label>
                    ) : <span />}
                    <Button type="submit" size="sm" disabled={!commentText.trim()}>
                      Post Comment
                    </Button>
                  </div>
                </form>
              )}
              {commentsQuery.data?.content.length ? (
                <ul className="space-y-2">
                  {commentsQuery.data.content.map((c) => (
                    <li
                      key={c.id}
                      className={`rounded-md border p-2.5 ${c.internal ? 'border-amber-200 bg-amber-50/60' : 'border-slate-200 bg-white'}`}
                    >
                      <div className="flex items-center justify-between">
                        <span className="font-semibold text-slate-800">
                          {c.authorNameSnapshot}
                          {c.internal && <Badge variant="warning" className="ml-1.5 text-[10px]">Internal QA</Badge>}
                        </span>
                        <span className="text-[11px] text-slate-400">{new Date(c.createdAt).toLocaleString()}</span>
                      </div>
                      <p className="mt-1 whitespace-pre-wrap text-slate-700">{c.content}</p>
                    </li>
                  ))}
                </ul>
              ) : (
                <p className="text-slate-500">No comments yet.</p>
              )}
            </CardContent>
          </Card>

          {/* Immutable Audit History */}
          <Card>
            <CardHeader>
              <CardTitle className="text-sm">Immutable Audit History</CardTitle>
            </CardHeader>
            <CardContent className="text-xs">
              {activitiesQuery.data?.content.length ? (
                <ol className="space-y-2 border-l-2 border-slate-200 pl-3">
                  {activitiesQuery.data.content.map((a) => (
                    <li key={a.id} className="space-y-0.5">
                      <p className="text-slate-800">
                        <span className="font-semibold">{a.actorNameSnapshot}</span>{' '}
                        <Badge variant="outline" className="mx-1 text-[10px]">{a.actorRoleSnapshot}</Badge>
                        {a.description}
                      </p>
                      {a.reason && <p className="text-slate-600">Reason: {a.reason}</p>}
                      <p className="text-[11px] text-slate-400">
                        {new Date(a.createdAt).toLocaleString()} · {a.activityType}
                      </p>
                    </li>
                  ))}
                </ol>
              ) : (
                <p className="text-slate-500">No audit entries yet.</p>
              )}
            </CardContent>
          </Card>
        </div>

        {/* Right sticky sidebar */}
        <div className="space-y-4">
          <Card>
            <CardHeader><CardTitle className="text-sm">Responsibility & Classification</CardTitle></CardHeader>
            <CardContent className="space-y-3 text-xs">
              <div>
                <p className="text-slate-500">Reporter</p>
                <p className="font-medium text-slate-900">{defect.reporterNameSnapshot}</p>
              </div>
              <div>
                <label htmlFor="assign-dev" className="mb-1 block text-slate-500">Developer Assignee</label>
                {canAssignDev ? (
                  <select
                    id="assign-dev"
                    value={defect.assigneeId ?? ''}
                    onChange={(e) => {
                      const val = e.target.value
                      assignMutation.mutate(
                        val ? { version: defect.version, assigneeId: val } : { version: defect.version, clearAssignee: true },
                        { onError: handleError },
                      )
                    }}
                    className="h-8 w-full rounded border border-slate-200 bg-white px-2 text-xs"
                  >
                    <option value="">Unassigned</option>
                    {membersQuery.data?.map((m) => <option key={m.userId} value={m.userId}>{m.fullName}</option>)}
                  </select>
                ) : (
                  <p className="font-medium text-slate-900">{memberName(defect.assigneeId)}</p>
                )}
              </div>
              <div>
                <label htmlFor="assign-qa" className="mb-1 block text-slate-500">QA Owner</label>
                {canAssignQa ? (
                  <select
                    id="assign-qa"
                    value={defect.qaOwnerId ?? ''}
                    onChange={(e) => {
                      const val = e.target.value
                      assignMutation.mutate(
                        val ? { version: defect.version, qaOwnerId: val } : { version: defect.version, clearQaOwner: true },
                        { onError: handleError },
                      )
                    }}
                    className="h-8 w-full rounded border border-slate-200 bg-white px-2 text-xs"
                  >
                    <option value="">Unassigned</option>
                    {membersQuery.data?.map((m) => <option key={m.userId} value={m.userId}>{m.fullName}</option>)}
                  </select>
                ) : (
                  <p className="font-medium text-slate-900">{memberName(defect.qaOwnerId)}</p>
                )}
              </div>
              <div>
                <label htmlFor="detail-severity" className="mb-1 block text-slate-500">Severity</label>
                {canMutateSeverity ? (
                  <select
                    id="detail-severity"
                    value={defect.severity}
                    onChange={(e) =>
                      updateMutation.mutate(
                        { version: defect.version, severity: e.target.value as DefectSeverity },
                        { onError: handleError },
                      )
                    }
                    className="h-8 w-full rounded border border-slate-200 bg-white px-2 text-xs"
                  >
                    {(['BLOCKER', 'CRITICAL', 'MAJOR', 'MINOR', 'TRIVIAL'] as DefectSeverity[]).map((s) => (
                      <option key={s} value={s}>{s}</option>
                    ))}
                  </select>
                ) : (
                  <DefectSeverityBadge severity={defect.severity} />
                )}
              </div>
              <div>
                <label htmlFor="detail-priority" className="mb-1 block text-slate-500">Priority</label>
                {canMutatePriority ? (
                  <select
                    id="detail-priority"
                    value={defect.priority}
                    onChange={(e) =>
                      updateMutation.mutate(
                        { version: defect.version, priority: e.target.value as DefectPriority },
                        { onError: handleError },
                      )
                    }
                    className="h-8 w-full rounded border border-slate-200 bg-white px-2 text-xs"
                  >
                    {(['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'] as DefectPriority[]).map((p) => (
                      <option key={p} value={p}>{p}</option>
                    ))}
                  </select>
                ) : (
                  <DefectPriorityBadge priority={defect.priority} />
                )}
              </div>
              <div className="border-t border-slate-100 pt-2">
                <p className="text-slate-500">Environment / Module</p>
                <p className="font-medium text-slate-900">{defect.environment ?? '—'} · {defect.module ?? '—'}</p>
              </div>
              <div>
                <p className="text-slate-500">Found / Fixed Build</p>
                <p className="font-mono font-medium text-slate-900">
                  {defect.foundInBuild} / {defect.fixedInBuild ?? '—'}
                </p>
              </div>
              <div>
                <p className="text-slate-500">Reopen Count</p>
                <p className="font-mono font-medium text-slate-900">{defect.reopenCount}</p>
              </div>
              {defect.duplicateOfDefectId && (
                <div>
                  <p className="text-slate-500">Duplicate Of</p>
                  <Link
                    to={`/workspaces/${workspaceId}/defects/${defect.duplicateOfDefectId}`}
                    className="font-mono font-semibold text-indigo-600 hover:underline"
                  >
                    {defect.duplicateOfDefectKey ?? defect.duplicateOfDefectId.slice(0, 8)}
                  </Link>
                </div>
              )}
              {defect.linkedIssueId && (
                <div>
                  <p className="text-slate-500">Linked Issue</p>
                  <Link
                    to={`/workspaces/${workspaceId}/issues`}
                    className="font-mono font-semibold text-indigo-600 hover:underline"
                  >
                    {defect.linkedIssueKey ?? defect.linkedIssueId.slice(0, 8)}
                  </Link>
                </div>
              )}
            </CardContent>
          </Card>

          <Card>
            <CardHeader><CardTitle className="text-sm">Related Links</CardTitle></CardHeader>
            <CardContent className="space-y-2 text-xs">
              {linksQuery.data?.length ? (
                <ul className="space-y-1.5">
                  {linksQuery.data.map((l) => (
                    <li key={l.id} className="flex items-center justify-between gap-2">
                      <span>
                        <Badge variant="outline" className="mr-1 text-[10px]">{l.linkType}</Badge>
                        {l.targetDefectKey}
                      </span>
                      {l.linkType !== 'DUPLICATE_OF' && !defect.archived && isAdmin && (
                        <button type="button" onClick={() => deleteLink.mutate(l.id)} aria-label="Remove link" className="text-rose-500">
                          <Trash2 className="h-3 w-3" />
                        </button>
                      )}
                    </li>
                  ))}
                </ul>
              ) : (
                <p className="text-slate-500">No linked defects.</p>
              )}
              {!defect.archived && (isAdmin || effectiveRole === 'QA' || effectiveRole === 'QA_LEAD') && (
                <div className="space-y-1.5 border-t border-slate-100 pt-2">
                  <select
                    aria-label="Link type"
                    value={linkType}
                    onChange={(e) => setLinkType(e.target.value as DefectLinkType)}
                    className="h-7 w-full rounded border border-slate-200 bg-white px-2 text-xs"
                  >
                    <option value="RELATED_TO">RELATED_TO</option>
                    <option value="REGRESSION_OF">REGRESSION_OF</option>
                    <option value="BLOCKS">BLOCKS</option>
                  </select>
                  <div className="flex gap-1">
                    <Input
                      aria-label="Target defect UUID"
                      value={linkTargetId}
                      onChange={(e) => setLinkTargetId(e.target.value)}
                      placeholder="Target defect UUID"
                      className="h-7 text-xs"
                    />
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      disabled={!linkTargetId.trim()}
                      onClick={() => {
                        createLink.mutate(
                          { targetDefectId: linkTargetId.trim(), linkType },
                          { onSuccess: () => setLinkTargetId(''), onError: handleError },
                        )
                      }}
                    >
                      Link
                    </Button>
                  </div>
                </div>
              )}
            </CardContent>
          </Card>
        </div>
      </div>

      {/* Transition modal */}
      <Dialog open={Boolean(pendingTransition)} onOpenChange={(next) => { if (!next) setPendingTransition(null) }}>
        <DialogHeader>
          <DialogTitle>{pendingTransition?.label}</DialogTitle>
        </DialogHeader>
        <form onSubmit={handleTransitionSubmit}>
          <DialogContent className="space-y-3">
            {pendingTransition?.requiresAssignee && (
              <div>
                <label htmlFor="tx-assignee" className="mb-1 block text-xs font-medium text-slate-700">Developer Assignee *</label>
                <select
                  id="tx-assignee"
                  required
                  value={txAssigneeId}
                  onChange={(e) => setTxAssigneeId(e.target.value)}
                  className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-sm"
                >
                  <option value="">Select developer...</option>
                  {membersQuery.data?.map((m) => <option key={m.userId} value={m.userId}>{m.fullName}</option>)}
                </select>
              </div>
            )}
            {pendingTransition?.requiresProposedResolution && (
              <div>
                <label htmlFor="tx-proposed" className="mb-1 block text-xs font-medium text-slate-700">Proposed Disposition *</label>
                <select
                  id="tx-proposed"
                  value={txProposed}
                  onChange={(e) => setTxProposed(e.target.value as DefectProposedResolutionType)}
                  className="h-9 w-full rounded-md border border-slate-200 bg-white px-2.5 text-sm"
                >
                  <option value="CANNOT_REPRODUCE">CANNOT_REPRODUCE</option>
                  <option value="NOT_A_BUG">NOT_A_BUG</option>
                </select>
              </div>
            )}
            {pendingTransition?.requiresDuplicateTarget && (
              <div>
                <label htmlFor="tx-dup" className="mb-1 block text-xs font-medium text-slate-700">Canonical Defect UUID *</label>
                <Input id="tx-dup" required value={txDuplicateId} onChange={(e) => setTxDuplicateId(e.target.value)} />
              </div>
            )}
            {pendingTransition?.requiresFixedInBuild && (
              <div>
                <label htmlFor="tx-build" className="mb-1 block text-xs font-medium text-slate-700">Fixed In Build *</label>
                <Input id="tx-build" required value={txFixedInBuild} onChange={(e) => setTxFixedInBuild(e.target.value)} />
              </div>
            )}
            {pendingTransition?.requiresResolutionNotes && (
              <div>
                <label htmlFor="tx-notes" className="mb-1 block text-xs font-medium text-slate-700">Resolution Notes * (min 10 chars)</label>
                <Textarea id="tx-notes" required minLength={10} value={txResolutionNotes} onChange={(e) => setTxResolutionNotes(e.target.value)} />
              </div>
            )}
            {pendingTransition?.requiresReason && (
              <div>
                <label htmlFor="tx-reason" className="mb-1 block text-xs font-medium text-slate-700">Reason *</label>
                <Textarea id="tx-reason" required value={txReason} onChange={(e) => setTxReason(e.target.value)} />
              </div>
            )}
          </DialogContent>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setPendingTransition(null)}>Cancel</Button>
            <Button type="submit" isLoading={transitionMutation.isPending}>Confirm</Button>
          </DialogFooter>
        </form>
      </Dialog>

      <ConfirmDialog
        open={archiveDialogOpen}
        onOpenChange={setArchiveDialogOpen}
        onConfirm={() => void handleArchiveToggle()}
        title={defect.archived ? 'Restore Defect' : 'Archive Defect'}
        description={
          defect.archived
            ? 'Restoring makes this defect active in the Bug Register again.'
            : 'Archiving hides this defect by default while preserving all comments, evidence, and immutable audit history.'
        }
        confirmLabel={defect.archived ? 'Restore' : 'Archive'}
        isPending={archiveMutation.isPending}
      />
    </div>
  )
}
