import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { qaAnalyticsApi } from '@/features/defects/api/qa-analytics-api'
import { QaDashboardPage } from '@/features/defects/qa-dashboard-page'

const WS_ID = '11111111-1111-1111-1111-111111111111'
const PROJ_ID = '22222222-2222-2222-2222-222222222222'
const QA_ID = '33333333-3333-3333-3333-333333333333'

vi.mock('recharts', async (importOriginal) => {
  const actual = await importOriginal<typeof import('recharts')>()
  return {
    ...actual,
    ResponsiveContainer: ({ children }: { children: React.ReactNode }) => (
      <div data-testid="chart-container">{children}</div>
    ),
  }
})

vi.mock('@/features/workspace/hooks/use-active-workspace', () => ({
  useActiveWorkspace: () => ({ workspaceId: WS_ID }),
}))

vi.mock('@/features/projects/hooks/use-projects', () => ({
  useProjectsQuery: () => ({
    data: { content: [{ id: PROJ_ID, projectKey: 'DPQA', name: 'QA Core' }] },
  }),
}))

vi.mock('@/features/workspace/hooks/use-workspaces', () => ({
  useWorkspaceMembersQuery: () => ({
    data: [{ userId: QA_ID, fullName: 'Asha QA' }],
  }),
}))

vi.mock('@/features/defects/api/qa-analytics-api', () => ({
  qaAnalyticsApi: {
    getSummary: vi.fn(),
    getTrends: vi.fn(),
    getWorkload: vi.fn(),
  },
}))

function renderPage() {
  const qc = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  })
  return render(
    <QueryClientProvider client={qc}>
      <QaDashboardPage />
    </QueryClientProvider>,
  )
}

describe('QaDashboardPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(qaAnalyticsApi.getTrends).mockResolvedValue({
      workspace_id: WS_ID,
      project_id: null,
      start_date: '2026-12-01',
      end_date: '2026-12-31',
      total_created: 5,
      total_resolved: 3,
      total_closed: 2,
      points: [],
    })
    vi.mocked(qaAnalyticsApi.getWorkload).mockResolvedValue({
      workspace_id: WS_ID,
      project_id: null,
      total_verification_backlog: 2,
      total_pending_qa_review: 1,
      unassigned_qa_count: 1,
      members: [
        {
          qa_owner_id: QA_ID,
          total_defects: 5,
          open_defects: 2,
          pending_qa_review: 1,
          awaiting_verification: 2,
        },
      ],
    })
  })

  it('shows loading state then renders KPI cards and QA workload', async () => {
    vi.mocked(qaAnalyticsApi.getSummary).mockResolvedValueOnce({
      workspace_id: WS_ID,
      project_id: null,
      as_of: '2027-01-02T12:00:00Z',
      total_defects: 10,
      open_defects: 4,
      resolved_or_closed_defects: 6,
      by_status: { NEW: 2, RESOLVED: 2, CLOSED: 4 },
      by_severity: { BLOCKER: 1, MAJOR: 9 },
      by_priority: { HIGH: 4, MEDIUM: 6 },
      aging_buckets: { '0-2d': 2, '3-7d': 2, '8-14d': 0, '15+d': 0 },
      reopened_defects_count: 1,
      total_reopen_events: 2,
      reopen_rate: 0.1,
      resolution_time: {
        resolved_count: 6,
        average_hours: 12.5,
        median_hours: 10.0,
        min_hours: 2.0,
        max_hours: 30.0,
      },
      verification_backlog_count: 2,
      pending_qa_review_count: 1,
    })

    renderPage()
    expect(screen.getByText(/Loading QA metrics/i)).toBeInTheDocument()
    expect(await screen.findByText('Total Defects')).toBeInTheDocument()
    expect(screen.getByText('Verification Backlog')).toBeInTheDocument()
    expect(screen.getByText('10.0%')).toBeInTheDocument()
    expect(await screen.findByText('Asha QA')).toBeInTheDocument()
    expect(screen.getByText(/Avg resolution: 12.5h/i)).toBeInTheDocument()
  })

  it('renders error state and retries on API failure', async () => {
    vi.mocked(qaAnalyticsApi.getSummary)
      .mockRejectedValueOnce(new Error('Analytics unavailable'))
      .mockResolvedValueOnce({
        workspace_id: WS_ID,
        project_id: null,
        as_of: '2027-01-02T12:00:00Z',
        total_defects: 0,
        open_defects: 0,
        resolved_or_closed_defects: 0,
        by_status: {},
        by_severity: {},
        by_priority: {},
        aging_buckets: { '0-2d': 0, '3-7d': 0, '8-14d': 0, '15+d': 0 },
        reopened_defects_count: 0,
        total_reopen_events: 0,
        reopen_rate: 0,
        resolution_time: {
          resolved_count: 0,
          average_hours: null,
          median_hours: null,
          min_hours: null,
          max_hours: null,
        },
        verification_backlog_count: 0,
        pending_qa_review_count: 0,
      })

    renderPage()
    const retryBtn = await screen.findByRole('button', { name: /Retry/i })
    fireEvent.click(retryBtn)
    expect(await screen.findByText('Total Defects')).toBeInTheDocument()
  })

  it('filters dashboard metrics by selected project', async () => {
    vi.mocked(qaAnalyticsApi.getSummary).mockResolvedValue({
      workspace_id: WS_ID,
      project_id: null,
      as_of: '2027-01-02T12:00:00Z',
      total_defects: 0,
      open_defects: 0,
      resolved_or_closed_defects: 0,
      by_status: {},
      by_severity: {},
      by_priority: {},
      aging_buckets: { '0-2d': 0, '3-7d': 0, '8-14d': 0, '15+d': 0 },
      reopened_defects_count: 0,
      total_reopen_events: 0,
      reopen_rate: 0,
      resolution_time: {
        resolved_count: 0,
        average_hours: null,
        median_hours: null,
        min_hours: null,
        max_hours: null,
      },
      verification_backlog_count: 0,
      pending_qa_review_count: 0,
    })

    renderPage()
    await screen.findByText('Total Defects')

    fireEvent.change(screen.getByLabelText('Filter dashboard by project'), {
      target: { value: PROJ_ID },
    })
    expect(qaAnalyticsApi.getSummary).toHaveBeenCalledWith(WS_ID, PROJ_ID)
  })
})
