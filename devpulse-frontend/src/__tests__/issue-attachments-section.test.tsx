import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { issueAttachmentApi } from '@/features/issues/api/issue-attachment-api'
import { IssueAttachmentsSection } from '@/features/issues/components/issue-attachments-section'

vi.mock('@/features/issues/api/issue-attachment-api', async (importOriginal) => {
  const actual =
    await importOriginal<typeof import('@/features/issues/api/issue-attachment-api')>()
  return {
    ...actual,
    issueAttachmentApi: {
      ...actual.issueAttachmentApi,
      listAttachments: vi.fn(),
      uploadAttachment: vi.fn(),
      downloadAttachment: vi.fn(),
      deleteAttachment: vi.fn(),
    },
  }
})

function renderWithQueryClient(ui: React.ReactElement) {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false },
      mutations: { retry: false },
    },
  })
  return render(<QueryClientProvider client={queryClient}>{ui}</QueryClientProvider>)
}

const WORKSPACE_ID = '11111111-1111-1111-1111-111111111111'
const PROJECT_ID = '22222222-2222-2222-2222-222222222222'
const ISSUE_ID = '33333333-3333-3333-3333-333333333333'

describe('IssueAttachmentsSection', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('renders empty state, validates empty/oversized files, and uploads/deletes an attachment', async () => {
    const mockAttachment = {
      id: '44444444-4444-4444-4444-444444444444',
      issueId: ISSUE_ID,
      originalFilename: 'qa-attachment.txt',
      contentType: 'text/plain',
      fileSize: 128,
      checksumSha256: 'abc123',
      uploadedBy: {
        id: '55555555-5555-5555-5555-555555555555',
        fullName: 'QA Phase17 Admin',
        email: 'qa.phase17.admin@devpulse.local',
      },
      createdAt: '2026-12-17T19:00:00Z',
    }

    vi.mocked(issueAttachmentApi.listAttachments)
      .mockResolvedValueOnce({
        content: [],
        page: 0,
        size: 20,
        totalElements: 0,
        totalPages: 0,
        first: true,
        last: true,
      })
      .mockResolvedValueOnce({
        content: [mockAttachment],
        page: 0,
        size: 20,
        totalElements: 1,
        totalPages: 1,
        first: true,
        last: true,
      })
      .mockResolvedValue({
        content: [],
        page: 0,
        size: 20,
        totalElements: 0,
        totalPages: 0,
        first: true,
        last: true,
      })

    vi.mocked(issueAttachmentApi.uploadAttachment).mockResolvedValueOnce(mockAttachment)
    vi.mocked(issueAttachmentApi.deleteAttachment).mockResolvedValueOnce(undefined)

    renderWithQueryClient(
      <IssueAttachmentsSection
        workspaceId={WORKSPACE_ID}
        projectId={PROJECT_ID}
        issueId={ISSUE_ID}
      />,
    )

    expect(await screen.findByText('No attachments yet')).toBeInTheDocument()

    const fileInput = screen.getByLabelText('Upload attachment') as HTMLInputElement

    // Reject empty 0-byte file
    const emptyFile = new File([], 'empty.txt', { type: 'text/plain' })
    fireEvent.change(fileInput, { target: { files: [emptyFile] } })
    expect(await screen.findByRole('alert')).toHaveTextContent('Cannot upload an empty file.')
    expect(issueAttachmentApi.uploadAttachment).not.toHaveBeenCalled()

    // Reject oversized (>10 MB) file
    const bigFile = new File(['x'], 'huge.bin', { type: 'application/octet-stream' })
    Object.defineProperty(bigFile, 'size', { value: 11 * 1024 * 1024 })
    fireEvent.change(fileInput, { target: { files: [bigFile] } })
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'File exceeds the 10 MB attachment size limit.',
    )

    // Upload valid file
    const validFile = new File(['hello devpulse'], 'qa-attachment.txt', { type: 'text/plain' })
    fireEvent.change(fileInput, { target: { files: [validFile] } })

    expect(await screen.findByText('Uploaded "qa-attachment.txt".')).toBeInTheDocument()
    expect(await screen.findByText('qa-attachment.txt')).toBeInTheDocument()

    // Delete attachment via confirmation dialog
    fireEvent.click(screen.getByRole('button', { name: 'Delete qa-attachment.txt' }))
    expect(
      await screen.findByRole('heading', { name: 'Delete attachment' }),
    ).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Delete attachment' }))

    await waitFor(() => {
      expect(issueAttachmentApi.deleteAttachment).toHaveBeenCalledWith(
        WORKSPACE_ID,
        PROJECT_ID,
        ISSUE_ID,
        mockAttachment.id,
      )
    })
    expect(await screen.findByText('Deleted "qa-attachment.txt".')).toBeInTheDocument()
    expect(await screen.findByText('No attachments yet')).toBeInTheDocument()
  })
})
