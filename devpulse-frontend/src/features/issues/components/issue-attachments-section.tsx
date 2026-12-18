import {
  AlertCircle,
  CheckCircle2,
  Download,
  Paperclip,
  RefreshCw,
  Trash2,
  Upload,
} from 'lucide-react'
import { useRef, useState, type ChangeEvent } from 'react'
import { Badge, Button, EmptyState, LoadingState } from '@/components/ui'
import { issueAttachmentApi } from '@/features/issues/api/issue-attachment-api'
import {
  useDeleteIssueAttachmentMutation,
  useIssueAttachmentsQuery,
  useUploadIssueAttachmentMutation,
} from '@/features/issues/hooks/use-issue-attachments'
import { formatIssueTimestamp } from '@/features/issues/lib/issue-detail-helpers'
import { ConfirmDialog } from '@/features/workspace/components/confirm-dialog'
import { normalizeApiError } from '@/lib/api-error'
import type { IssueAttachmentResponse } from '@/types/issue'

export interface IssueAttachmentsSectionProps {
  workspaceId: string
  projectId: string
  issueId: string
}

const MAX_ATTACHMENT_BYTES = 10 * 1024 * 1024

function formatFileSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 0) return '0 B'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

export function IssueAttachmentsSection({
  workspaceId,
  projectId,
  issueId,
}: IssueAttachmentsSectionProps) {
  const fileInputRef = useRef<HTMLInputElement | null>(null)
  const scopeKey = `${workspaceId}:${projectId}:${issueId}`
  const [prevScopeKey, setPrevScopeKey] = useState(scopeKey)
  const [actionError, setActionError] = useState<string | null>(null)
  const [actionSuccess, setActionSuccess] = useState<string | null>(null)
  const [downloadingId, setDownloadingId] = useState<string | null>(null)
  const [attachmentToDelete, setAttachmentToDelete] = useState<IssueAttachmentResponse | null>(
    null,
  )
  const [deleteError, setDeleteError] = useState<string | null>(null)

  if (prevScopeKey !== scopeKey) {
    setPrevScopeKey(scopeKey)
    setActionError(null)
    setActionSuccess(null)
    setDownloadingId(null)
    setAttachmentToDelete(null)
    setDeleteError(null)
  }

  const attachmentsQuery = useIssueAttachmentsQuery(workspaceId, projectId, issueId, {
    page: 0,
    size: 20,
  })
  const uploadMutation = useUploadIssueAttachmentMutation(workspaceId, projectId, issueId)
  const deleteMutation = useDeleteIssueAttachmentMutation(workspaceId, projectId, issueId)

  const attachments = attachmentsQuery.data?.content ?? []
  const totalAttachments = attachmentsQuery.data?.totalElements ?? 0
  const listError = attachmentsQuery.isError ? normalizeApiError(attachmentsQuery.error) : null

  const handleFileChange = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0]
    event.target.value = ''
    if (!file) return

    setActionError(null)
    setActionSuccess(null)

    if (file.size === 0) {
      setActionError('Cannot upload an empty file.')
      return
    }
    if (file.size > MAX_ATTACHMENT_BYTES) {
      setActionError('File exceeds the 10 MB attachment size limit.')
      return
    }

    try {
      const created = await uploadMutation.mutateAsync(file)
      setActionSuccess(`Uploaded "${created.originalFilename}".`)
    } catch (error) {
      setActionError(normalizeApiError(error).message)
    }
  }

  const handleDownload = async (attachment: IssueAttachmentResponse) => {
    setActionError(null)
    setDownloadingId(attachment.id)
    try {
      const blob = await issueAttachmentApi.downloadAttachment(
        workspaceId,
        projectId,
        issueId,
        attachment.id,
      )
      const objectUrl = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = objectUrl
      link.download = attachment.originalFilename
      document.body.appendChild(link)
      link.click()
      link.remove()
      URL.revokeObjectURL(objectUrl)
    } catch (error) {
      setActionError(normalizeApiError(error).message)
    } finally {
      setDownloadingId(null)
    }
  }

  const handleConfirmDelete = async () => {
    if (!attachmentToDelete) return
    setDeleteError(null)
    setActionError(null)
    setActionSuccess(null)

    try {
      await deleteMutation.mutateAsync(attachmentToDelete.id)
      const deletedName = attachmentToDelete.originalFilename
      setAttachmentToDelete(null)
      setActionSuccess(`Deleted "${deletedName}".`)
    } catch (error) {
      setDeleteError(normalizeApiError(error).message)
    }
  }

  return (
    <section className="space-y-3 border-t border-slate-100 pt-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <h3 className="flex items-center gap-1.5 text-xs font-medium uppercase tracking-wide text-slate-400">
            <Paperclip className="h-3.5 w-3.5" aria-hidden="true" />
            Attachments
          </h3>
          {attachmentsQuery.isSuccess && (
            <Badge variant="default">{totalAttachments}</Badge>
          )}
        </div>

        <div className="flex items-center gap-2">
          <input
            ref={fileInputRef}
            id={`issue-attachment-input-${issueId}`}
            name="attachment"
            type="file"
            aria-label="Upload attachment"
            className="sr-only"
            onChange={(event) => void handleFileChange(event)}
          />
          <Button
            type="button"
            variant="secondary"
            size="sm"
            isLoading={uploadMutation.isPending}
            disabled={uploadMutation.isPending}
            onClick={() => fileInputRef.current?.click()}
          >
            <Upload className="h-3.5 w-3.5" aria-hidden="true" />
            Upload file
          </Button>
        </div>
      </div>

      {actionSuccess && (
        <div
          role="status"
          className="flex items-center gap-2 rounded-md border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs font-medium text-emerald-800"
        >
          <CheckCircle2 className="h-3.5 w-3.5 shrink-0 text-emerald-600" aria-hidden="true" />
          <span>{actionSuccess}</span>
        </div>
      )}

      {actionError && (
        <div
          role="alert"
          className="flex items-center gap-2 rounded-md border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700"
        >
          <AlertCircle className="h-3.5 w-3.5 shrink-0 text-rose-600" aria-hidden="true" />
          <span>{actionError}</span>
        </div>
      )}

      {attachmentsQuery.isLoading ? (
        <LoadingState label="Loading attachments..." className="py-4" />
      ) : attachmentsQuery.isError ? (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-rose-200 bg-rose-50/70 px-3 py-2.5 text-xs text-rose-700">
          <div className="flex items-center gap-2">
            <AlertCircle className="h-4 w-4 shrink-0 text-rose-600" aria-hidden="true" />
            <span>{listError?.message ?? 'Unable to load attachments.'}</span>
          </div>
          <Button
            type="button"
            variant="secondary"
            size="sm"
            onClick={() => void attachmentsQuery.refetch()}
            isLoading={attachmentsQuery.isFetching}
            disabled={attachmentsQuery.isFetching}
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            Retry
          </Button>
        </div>
      ) : attachments.length === 0 ? (
        <EmptyState
          icon={Paperclip}
          title="No attachments yet"
          description="Upload logs, screenshots, or specs to keep artifacts with this issue."
          className="py-4"
        />
      ) : (
        <ul className="space-y-2">
          {attachments.map((attachment) => (
            <li
              key={attachment.id}
              className="flex flex-wrap items-center justify-between gap-3 rounded-md border border-slate-200 bg-white px-3 py-2 text-xs"
            >
              <div className="min-w-0 flex-1 space-y-0.5">
                <p className="truncate font-medium text-slate-900">
                  {attachment.originalFilename}
                </p>
                <p className="truncate text-[11px] text-slate-500">
                  {formatFileSize(attachment.fileSize)} · Uploaded by{' '}
                  {attachment.uploadedBy?.fullName || 'Unknown'} ·{' '}
                  {formatIssueTimestamp(attachment.createdAt)}
                </p>
              </div>
              <div className="flex shrink-0 items-center gap-1.5">
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  isLoading={downloadingId === attachment.id}
                  disabled={downloadingId === attachment.id || deleteMutation.isPending}
                  onClick={() => void handleDownload(attachment)}
                  aria-label={`Download ${attachment.originalFilename}`}
                >
                  <Download className="h-3.5 w-3.5" aria-hidden="true" />
                  Download
                </Button>
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  disabled={deleteMutation.isPending}
                  onClick={() => {
                    setDeleteError(null)
                    setAttachmentToDelete(attachment)
                  }}
                  aria-label={`Delete ${attachment.originalFilename}`}
                  className="text-rose-600 hover:bg-rose-50 hover:text-rose-700"
                >
                  <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                  Delete
                </Button>
              </div>
            </li>
          ))}
        </ul>
      )}

      {attachmentToDelete && (
        <ConfirmDialog
          open={Boolean(attachmentToDelete)}
          onOpenChange={(nextOpen) => {
            if (!nextOpen && !deleteMutation.isPending) {
              setAttachmentToDelete(null)
              setDeleteError(null)
            }
          }}
          title="Delete attachment"
          description={`Permanently delete "${attachmentToDelete.originalFilename}"? The stored file will be queued for cleanup.`}
          confirmLabel="Delete attachment"
          confirmVariant="danger"
          isPending={deleteMutation.isPending}
          errorMessage={deleteError}
          onConfirm={handleConfirmDelete}
        />
      )}
    </section>
  )
}
