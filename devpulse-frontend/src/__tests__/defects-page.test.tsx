import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defectApi } from '@/features/defects/api/defect-api'
import { DefectsPage } from '@/features/defects/defects-page'
import type { DefectResponse } from '@/types/defect'

const WS_ID = '11111111-1111-1111-1111-111111111111'
const PROJ_ID = '22222222-2222-2222-2222-222222222222'
const USER_ID = '33333333-3333-3333-3333-333333333333'

let mockEffectiveQaRole: 'QA' | 'NONE' = 'QA'

vi.mock('@/features/auth/hooks/use-auth', () => ({
  useAuth: () => ({
    user: { id: USER_ID, fullName: 'QA Engineer', email: 'qa@devpulse.local' },
    isAuthenticated: true,
  }),
}))

vi.mock('@/features/workspace/hooks/use-active-workspace', () => ({
  useActiveWorkspace: () => ({
    workspaceId: WS_ID,
    workspace: { id: WS_ID, name: 'QA Workspace', role: 'MEMBER' },
  }),
}))

vi.mock('@/features/workspace/hooks/use-workspaces', () => ({
  useWorkspaceMembersQuery: () => ({
    data: [
      {
        userId: USER_ID,
        fullName: 'QA Engineer',
        email: 'qa@devpulse.local',
        role: 'MEMBER',
        effectiveQaRole: mockEffectiveQaRole,
      },
    ],
  }),
}))

vi.mock('@/features/projects/hooks/use-projects', () => ({
  useProjectsQuery: () => ({
    data: {
      content: [{ id: PROJ_ID, projectKey: 'DPQA', name: 'QA Core' }],
    },
  }),
}))

vi.mock('@/features/defects/api/defect-api', () => ({
  defectApi: {
    list: vi.fn(),
    bulkAction: vi.fn(),
    exportCsv: vi.fn(),
  },
}))

function makeDefect(overrides: Partial<DefectResponse> = {}): DefectResponse {
  return {
    id: '44444444-4444-4444-4444-444444444444',
    workspaceId: WS_ID,
    projectId: PROJ_ID,
    defectKey: 'DPQA-DEF-1',
    title: 'Checkout button unresponsive on Safari',
    description: null,
    module: 'Checkout',
    environment: 'STAGING',
    environmentDetails: null,
    foundInBuild: '1.2.0',
    fixedInBuild: null,
    stepsToReproduce: 'Click Checkout',
    expectedResult: 'Proceeds',
    actualResult: 'No response',
    severity: 'CRITICAL',
    priority: 'HIGH',
    status: 'NEW',
    resolutionType: null,
    proposedResolutionType: null,
    resolutionNotes: null,
    reopenReason: null,
    reopenCount: 0,
    reporterId: USER_ID,
    reporterNameSnapshot: 'QA Engineer',
    assigneeId: null,
    qaOwnerId: USER_ID,
    lastResolvedById: null,
    lastResolvedByNameSnapshot: null,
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
    resolvedAt: null,
    verifiedAt: null,
    closedAt: null,
    reopenedAt: null,
    version: 0,
    labels: [],
    createdAt: '2027-01-02T10:00:00Z',
    updatedAt: '2027-01-02T10:00:00Z',
    ...overrides,
  }
}

function renderPage() {
  const qc = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  return render(
    <QueryClientProvider client={qc}>
      <MemoryRouter>
        <DefectsPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

describe('DefectsPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockEffectiveQaRole = 'QA'
  })

  it('shows loading state then renders defect rows', async () => {
    vi.mocked(defectApi.list).mockResolvedValueOnce({
      content: [makeDefect()],
      page: 0,
      size: 25,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })

    renderPage()
    expect(screen.getByText(/Loading bug register/i)).toBeInTheDocument()
    expect(await screen.findByText('DPQA-DEF-1')).toBeInTheDocument()
    expect(screen.getByText('Checkout button unresponsive on Safari')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /New Defect|Report Defect/i })).toBeInTheDocument()
  })

  it('renders empty state when workspace has no defects', async () => {
    vi.mocked(defectApi.list).mockResolvedValueOnce({
      content: [],
      page: 0,
      size: 25,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
    })

    renderPage()
    expect(await screen.findByText(/No defects match your filters/i)).toBeInTheDocument()
  })

  it('renders error state and retries when API fails', async () => {
    vi.mocked(defectApi.list)
      .mockRejectedValueOnce(new Error('Network down'))
      .mockResolvedValueOnce({
        content: [makeDefect()],
        page: 0,
        size: 25,
        totalElements: 1,
        totalPages: 1,
        first: true,
        last: true,
      })

    renderPage()
    const retryBtn = await screen.findByRole('button', { name: /Retry/i })
    fireEvent.click(retryBtn)
    expect(await screen.findByText('DPQA-DEF-1')).toBeInTheDocument()
  })

  it('hides defect creation action for NONE role', async () => {
    mockEffectiveQaRole = 'NONE'
    vi.mocked(defectApi.list).mockResolvedValueOnce({
      content: [makeDefect()],
      page: 0,
      size: 25,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })

    renderPage()
    expect(await screen.findByText('DPQA-DEF-1')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /New Defect|Report Defect/i })).not.toBeInTheDocument()
  })

  it('refetches with updated search filter', async () => {
    vi.mocked(defectApi.list).mockResolvedValue({
      content: [makeDefect()],
      page: 0,
      size: 25,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })

    renderPage()
    await screen.findByText('DPQA-DEF-1')

    const searchInput = screen.getByPlaceholderText(/Search/i)
    fireEvent.change(searchInput, { target: { value: 'Safari' } })
    await waitFor(() => {
      const lastCall = vi.mocked(defectApi.list).mock.calls.at(-1)
      expect(lastCall?.[1]?.search).toBe('Safari')
    })
  })
})
