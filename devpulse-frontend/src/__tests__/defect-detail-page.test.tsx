import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defectApi } from '@/features/defects/api/defect-api'
import { DefectDetailPage } from '@/features/defects/defect-detail-page'
import type { DefectResponse } from '@/types/defect'

const WS_ID = '11111111-1111-1111-1111-111111111111'
const PROJ_ID = '22222222-2222-2222-2222-222222222222'
const DEFECT_ID = '44444444-4444-4444-4444-444444444444'
const USER_ID = '33333333-3333-3333-3333-333333333333'
const DEV_ID = '55555555-5555-5555-5555-555555555555'

let mockRole: 'QA' | 'ADMIN' | 'NONE' = 'QA'

vi.mock('@/features/auth/hooks/use-auth', () => ({
  useAuth: () => ({
    user: { id: USER_ID, fullName: 'QA Verifier', email: 'qa@devpulse.local' },
    isAuthenticated: true,
  }),
}))

vi.mock('@/features/workspace/hooks/use-active-workspace', () => ({
  useActiveWorkspace: () => ({
    workspaceId: WS_ID,
    workspace: { id: WS_ID, name: 'QA Workspace', role: mockRole === 'ADMIN' ? 'ADMIN' : 'MEMBER' },
  }),
}))

vi.mock('@/features/workspace/hooks/use-workspaces', () => ({
  useWorkspaceMembersQuery: () => ({
    data: [
      {
        userId: USER_ID,
        fullName: 'QA Verifier',
        email: 'qa@devpulse.local',
        role: mockRole === 'ADMIN' ? 'ADMIN' : 'MEMBER',
        effectiveQaRole: mockRole,
      },
      {
        userId: DEV_ID,
        fullName: 'Dev User',
        email: 'dev@devpulse.local',
        role: 'MEMBER',
        effectiveQaRole: 'DEVELOPER',
      },
    ],
  }),
}))

vi.mock('@/features/defects/api/defect-api', () => ({
  defectApi: {
    getByWorkspace: vi.fn(),
    listLinks: vi.fn(),
    listComments: vi.fn(),
    listAttachments: vi.fn(),
    listActivities: vi.fn(),
    transition: vi.fn(),
    archive: vi.fn(),
    restore: vi.fn(),
    assign: vi.fn(),
    update: vi.fn(),
  },
}))

function makeDefect(overrides: Partial<DefectResponse> = {}): DefectResponse {
  return {
    id: DEFECT_ID,
    workspaceId: WS_ID,
    projectId: PROJ_ID,
    defectKey: 'DPQA-DEF-10',
    title: 'API timeout under heavy filter query',
    description: 'Times out after 10s.',
    module: 'Search',
    environment: 'STAGING',
    environmentDetails: null,
    foundInBuild: '2.0.1',
    fixedInBuild: '2.0.2',
    stepsToReproduce: 'Run filter search',
    expectedResult: 'Returns in <500ms',
    actualResult: 'HTTP 504',
    severity: 'BLOCKER',
    priority: 'CRITICAL',
    status: 'RESOLVED',
    resolutionType: 'FIXED',
    proposedResolutionType: null,
    resolutionNotes: 'Added index on status',
    reopenReason: null,
    reopenCount: 0,
    reporterId: DEV_ID,
    reporterNameSnapshot: 'Dev User',
    assigneeId: DEV_ID,
    qaOwnerId: USER_ID,
    lastResolvedById: DEV_ID,
    lastResolvedByNameSnapshot: 'Dev User',
    proposedResolutionById: null,
    verifiedById: null,
    verifiedByNameSnapshot: null,
    closedById: null,
    closedByNameSnapshot: null,
    duplicateOfDefectId: null,
    duplicateOfDefectKey: null,
    linkedIssueId: null,
    linkedIssueKey: null,
    dueDate: null,
    archived: false,
    archivedAt: null,
    archivedById: null,
    archiveReason: null,
    triagedAt: null,
    startedAt: null,
    reviewRequestedAt: null,
    resolvedAt: '2027-01-02T10:00:00Z',
    verifiedAt: null,
    closedAt: null,
    reopenedAt: null,
    version: 1,
    labels: [],
    createdAt: '2027-01-02T09:00:00Z',
    updatedAt: '2027-01-02T10:00:00Z',
    ...overrides,
  }
}

function emptyPage() {
  return { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0, first: true, last: true }
}

function renderPage() {
  const qc = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  return render(
    <QueryClientProvider client={qc}>
      <MemoryRouter initialEntries={[`/defects/${DEFECT_ID}`]}>
        <Routes>
          <Route path="/defects/:defectId" element={<DefectDetailPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

describe('DefectDetailPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockRole = 'QA'
    vi.mocked(defectApi.listLinks).mockResolvedValue([])
    vi.mocked(defectApi.listComments).mockResolvedValue(emptyPage())
    vi.mocked(defectApi.listAttachments).mockResolvedValue(emptyPage())
    vi.mocked(defectApi.listActivities).mockResolvedValue({
      content: [
        {
          id: 'act-1',
          defectId: DEFECT_ID,
          actorId: DEV_ID,
          actorNameSnapshot: 'Dev User',
          actorRoleSnapshot: 'DEVELOPER',
          activityType: 'DEFECT_RESOLVED',
          fieldName: 'status',
          previousValue: { status: 'IN_PROGRESS' },
          newValue: { status: 'RESOLVED' },
          reason: null,
          description: 'changed status from IN_PROGRESS to RESOLVED',
          metadata: {},
          requestId: null,
          createdAt: '2027-01-02T10:00:00Z',
        },
      ],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
  })

  it('renders loading, defect details, activity history, and valid QA transitions', async () => {
    vi.mocked(defectApi.getByWorkspace).mockResolvedValueOnce(makeDefect())

    renderPage()
    expect(screen.getByText(/Loading defect/i)).toBeInTheDocument()
    expect(await screen.findByText('DPQA-DEF-10')).toBeInTheDocument()
    expect(screen.getByText('API timeout under heavy filter query')).toBeInTheDocument()
    expect(await screen.findByText(/changed status from IN_PROGRESS to RESOLVED/i)).toBeInTheDocument()

    // Independent QA sees Verified and Reopened, never direct Closed
    expect(screen.queryByRole('button', { name: /^Close$/i })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Verify/i })).toBeInTheDocument()
  })

  it('blocks self-verification on RESOLVED defects via separation of duties', async () => {
    mockRole = 'ADMIN'
    vi.mocked(defectApi.getByWorkspace).mockResolvedValueOnce(
      makeDefect({ lastResolvedById: USER_ID }),
    )

    renderPage()
    expect(await screen.findByText('DPQA-DEF-10')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Verify/i })).not.toBeInTheDocument()
    expect(screen.getByText(/Separation of duties/i)).toBeInTheDocument()
  })

  it('renders error state with back link on API failure', async () => {
    vi.mocked(defectApi.getByWorkspace).mockRejectedValueOnce(new Error('Defect not found'))

    renderPage()
    expect(await screen.findByText(/Something went wrong\. Please try again\./i)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Back to Bug Register/i })).toBeInTheDocument()
  })
})
