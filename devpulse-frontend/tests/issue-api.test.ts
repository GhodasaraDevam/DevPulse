import assert from 'node:assert/strict'
import { beforeEach, describe, it } from 'node:test'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { apiClient, resetApiAuthState, setApiAccessToken } from '../src/api/client.ts'
import {
  buildMemberSummaryMap,
  formatIssueDueDate,
  formatIssueTimestamp,
  getSafeLabelColor,
  resolveMemberSummary,
} from '../src/features/issues/lib/issue-detail-helpers.ts'
import {
  buildCreateIssuePayload,
  buildUpdateIssuePayload,
  getInitialUpdateIssueFormValues,
  hasIssueUpdateChanges,
  ISSUE_DESCRIPTION_MAX_LENGTH,
  ISSUE_TITLE_MAX_LENGTH,
  validateCreateIssueForm,
  validateUpdateIssueForm,
} from '../src/features/issues/lib/issue-form-helpers.ts'
import type { IssueListParams, IssueResponse, IssueStatus } from '../src/types/issue.ts'
import {
  buildMemberNameMap,
  hasActiveIssueFilters,
  resolveMemberDisplayName,
} from '../src/features/issues/lib/issue-list-helpers.ts'
import {
  canTransitionIssueStatus,
  getAllowedIssueStatusTransitions,
  getIssueStatusLabel,
} from '../src/features/issues/lib/issue-status-transitions.ts'
import { normalizeApiError } from '../src/lib/api-error.ts'
import type { IssueListParams, IssueStatus } from '../src/types/issue.ts'

function makeAxiosResponse(config: InternalAxiosRequestConfig, status: number, data: unknown) {
  return {
    data,
    status,
    statusText: String(status),
    headers: {},
    config,
  }
}

function makeAxiosError(config: InternalAxiosRequestConfig, status: number, data: unknown) {
  return new AxiosError(
    `Request failed with status code ${status}`,
    'ERR_BAD_REQUEST',
    config,
    null,
    makeAxiosResponse(config, status, data),
  )
}

function serializeIssueListParams(params: IssueListParams = {}): Record<string, string | number> {
  const query: Record<string, string | number> = {
    page: params.page ?? 0,
    size: params.size ?? 20,
    sort: params.sort ?? 'createdAt,DESC',
  }
  if (params.status) query.status = params.status
  if (params.priority) query.priority = params.priority
  if (params.issueType) query.issueType = params.issueType
  if (params.assigneeId?.trim()) query.assigneeId = params.assigneeId.trim()
  if (params.reporterId?.trim()) query.reporterId = params.reporterId.trim()
  if (params.labelId?.trim()) query.labelId = params.labelId.trim()
  if (params.search?.trim()) query.search = params.search.trim()
  return query
}

describe('issue API contract via apiClient', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
    setApiAccessToken('valid-access-token')
  })

  it('fetches paginated issues with page 0 and omits empty optional filters', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedParams: unknown
    let capturedAuth: string | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedParams = config.params
      capturedAuth = config.headers.Authorization as string | undefined
      return makeAxiosResponse(config, 200, {
        content: [
          {
            id: 'issue-1',
            workspaceId: 'ws-1',
            projectId: 'proj-1',
            issueKey: 'AUTH-1',
            title: 'Implement token refresh',
            description: 'Rotate refresh cookie safely',
            issueType: 'TASK',
            status: 'BACKLOG',
            priority: 'HIGH',
            reporterId: 'u-1',
            assigneeId: 'u-2',
            dueDate: '2026-12-20',
            labels: [],
            createdAt: '2026-12-06T10:00:00Z',
            updatedAt: '2026-12-06T10:00:00Z',
          },
        ],
        page: 0,
        size: 20,
        totalElements: 1,
        totalPages: 1,
        first: true,
        last: true,
      })
    }) as AxiosAdapter

    const queryParams = serializeIssueListParams({
      page: 0,
      status: 'BACKLOG',
      priority: 'HIGH',
      issueType: 'TASK',
      assigneeId: '  ',
      search: '  token  ',
    })

    const res = await apiClient.get('/api/v1/workspaces/ws-1/projects/proj-1/issues', {
      params: queryParams,
    })

    assert.equal(capturedMethod, 'get')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws-1/projects/proj-1/issues')
    assert.equal(capturedAuth, 'Bearer valid-access-token')
    assert.deepEqual(capturedParams, {
      page: 0,
      size: 20,
      sort: 'createdAt,DESC',
      status: 'BACKLOG',
      priority: 'HIGH',
      issueType: 'TASK',
      search: 'token',
    })
    assert.equal('assigneeId' in (capturedParams as Record<string, unknown>), false)
    assert.equal('reporterId' in (capturedParams as Record<string, unknown>), false)
    assert.equal('labelId' in (capturedParams as Record<string, unknown>), false)
    assert.equal(res.status, 200)
    assert.equal(res.data.page, 0)
    assert.equal(res.data.content[0].issueKey, 'AUTH-1')
  })

  it('fetches issue detail from GET /api/v1/workspaces/{workspaceId}/projects/{projectId}/issues/{issueId}', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      return makeAxiosResponse(config, 200, {
        id: 'issue-1',
        workspaceId: 'ws-1',
        projectId: 'proj-1',
        issueKey: 'AUTH-1',
        title: 'Implement token refresh',
        description: null,
        issueType: 'BUG',
        status: 'TODO',
        priority: 'CRITICAL',
        reporterId: 'u-1',
        assigneeId: null,
        dueDate: null,
        labels: [{ id: 'lbl-1', workspaceId: 'ws-1', name: 'security', color: '#e11d48', createdAt: '2026-12-06T09:00:00Z' }],
        createdAt: '2026-12-06T10:00:00Z',
        updatedAt: '2026-12-06T11:00:00Z',
      })
    }) as AxiosAdapter

    const res = await apiClient.get('/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1')

    assert.equal(capturedMethod, 'get')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1')
    assert.equal(res.status, 200)
    assert.equal(res.data.issueKey, 'AUTH-1')
    assert.equal(res.data.labels.length, 1)
  })

  it('creates an issue via POST /api/v1/workspaces/{workspaceId}/projects/{projectId}/issues', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedBody: Record<string, unknown> | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedBody = JSON.parse(config.data as string) as Record<string, unknown>
      return makeAxiosResponse(config, 201, {
        id: 'issue-2',
        workspaceId: 'ws-1',
        projectId: 'proj-1',
        issueKey: 'AUTH-2',
        title: 'Add audit log',
        description: 'Track changes',
        issueType: 'FEATURE',
        status: 'BACKLOG',
        priority: 'MEDIUM',
        reporterId: 'u-1',
        assigneeId: 'u-2',
        dueDate: '2026-12-31',
        labels: [],
        createdAt: '2026-12-06T12:00:00Z',
        updatedAt: '2026-12-06T12:00:00Z',
      })
    }) as AxiosAdapter

    const res = await apiClient.post('/api/v1/workspaces/ws-1/projects/proj-1/issues', {
      title: 'Add audit log',
      description: 'Track changes',
      issueType: 'FEATURE',
      priority: 'MEDIUM',
      assigneeId: 'u-2',
      dueDate: '2026-12-31',
    })

    assert.equal(capturedMethod, 'post')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws-1/projects/proj-1/issues')
    assert.deepEqual(capturedBody, {
      title: 'Add audit log',
      description: 'Track changes',
      issueType: 'FEATURE',
      priority: 'MEDIUM',
      assigneeId: 'u-2',
      dueDate: '2026-12-31',
    })
    assert.equal(res.status, 201)
    assert.equal(res.data.status, 'BACKLOG')
  })

  it('updates an issue via PATCH with partial payload', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedBody: Record<string, unknown> | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedBody = JSON.parse(config.data as string) as Record<string, unknown>
      return makeAxiosResponse(config, 200, {
        id: 'issue-1',
        workspaceId: 'ws-1',
        projectId: 'proj-1',
        issueKey: 'AUTH-1',
        title: 'Updated title',
        description: null,
        issueType: 'TASK',
        status: 'TODO',
        priority: 'CRITICAL',
        reporterId: 'u-1',
        assigneeId: null,
        dueDate: null,
        labels: [],
        createdAt: '2026-12-06T10:00:00Z',
        updatedAt: '2026-12-06T12:30:00Z',
      })
    }) as AxiosAdapter

    const res = await apiClient.patch('/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1', {
      title: 'Updated title',
      priority: 'CRITICAL',
    })

    assert.equal(capturedMethod, 'patch')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1')
    assert.deepEqual(capturedBody, {
      title: 'Updated title',
      priority: 'CRITICAL',
    })
    assert.equal(res.status, 200)
    assert.equal(res.data.priority, 'CRITICAL')
  })

  it('updates issue status via PATCH .../status', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedBody: Record<string, unknown> | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedBody = JSON.parse(config.data as string) as Record<string, unknown>
      return makeAxiosResponse(config, 200, {
        id: 'issue-1',
        workspaceId: 'ws-1',
        projectId: 'proj-1',
        issueKey: 'AUTH-1',
        title: 'Updated title',
        description: null,
        issueType: 'TASK',
        status: 'TODO',
        priority: 'HIGH',
        reporterId: 'u-1',
        assigneeId: null,
        dueDate: null,
        labels: [],
        createdAt: '2026-12-06T10:00:00Z',
        updatedAt: '2026-12-06T12:45:00Z',
      })
    }) as AxiosAdapter

    const res = await apiClient.patch(
      '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/status',
      { status: 'TODO' },
    )

    assert.equal(capturedMethod, 'patch')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/status')
    assert.deepEqual(capturedBody, { status: 'TODO' })
    assert.equal(res.data.status, 'TODO')
  })

  it('normalizes 400 validation errors and 409 invalid status transition errors', async () => {
    apiClient.defaults.adapter = (async (config) => {
      if (config.url?.endsWith('/status')) {
        throw makeAxiosError(config, 409, {
          error: 'conflict',
          message: 'Transition from BACKLOG to DONE is not allowed',
          details: {},
        })
      }
      throw makeAxiosError(config, 400, {
        error: 'validation_error',
        message: 'Request validation failed',
        details: {
          title: 'Issue title must be between 2 and 200 characters',
        },
      })
    }) as AxiosAdapter

    let err400: unknown
    try {
      await apiClient.post('/api/v1/workspaces/ws-1/projects/proj-1/issues', {
        title: 'A',
        issueType: 'TASK',
        priority: 'LOW',
      })
    } catch (e) {
      err400 = e
    }
    const normalized400 = normalizeApiError(err400)
    assert.equal(normalized400.status, 400)
    assert.equal(normalized400.code, 'validation_error')
    assert.equal(
      normalized400.fieldErrors.title,
      'Issue title must be between 2 and 200 characters',
    )

    let err409: unknown
    try {
      await apiClient.patch('/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/status', {
        status: 'DONE',
      })
    } catch (e) {
      err409 = e
    }
    const normalized409 = normalizeApiError(err409)
    assert.equal(normalized409.status, 409)
    assert.equal(normalized409.code, 'conflict')
    assert.equal(normalized409.message, 'Transition from BACKLOG to DONE is not allowed')
  })
})

describe('issue status transition helper', () => {
  it('returns exact backend-allowed transitions for every status', () => {
    const expected: Record<IssueStatus, IssueStatus[]> = {
      BACKLOG: ['TODO', 'CANCELLED'],
      TODO: ['IN_PROGRESS', 'BACKLOG', 'CANCELLED'],
      IN_PROGRESS: ['IN_REVIEW', 'TODO', 'CANCELLED'],
      IN_REVIEW: ['IN_PROGRESS', 'DONE', 'CANCELLED'],
      DONE: ['TODO'],
      CANCELLED: ['TODO'],
    }

    for (const [status, allowed] of Object.entries(expected) as Array<[IssueStatus, IssueStatus[]]>) {
      assert.deepEqual([...getAllowedIssueStatusTransitions(status)], allowed)
    }
  })

  it('rejects disallowed transitions', () => {
    assert.equal(canTransitionIssueStatus('BACKLOG', 'DONE'), false)
    assert.equal(canTransitionIssueStatus('BACKLOG', 'IN_PROGRESS'), false)
    assert.equal(canTransitionIssueStatus('DONE', 'IN_PROGRESS'), false)
    assert.equal(canTransitionIssueStatus('CANCELLED', 'DONE'), false)
    assert.equal(canTransitionIssueStatus('IN_REVIEW', 'DONE'), true)
  })

  it('never includes current status in allowed transitions and maps readable labels', () => {
    const allStatuses: IssueStatus[] = [
      'BACKLOG',
      'TODO',
      'IN_PROGRESS',
      'IN_REVIEW',
      'DONE',
      'CANCELLED',
    ]

    for (const status of allStatuses) {
      assert.equal(getAllowedIssueStatusTransitions(status).includes(status), false)
      assert.equal(canTransitionIssueStatus(status, status), false)
    }

    assert.equal(getIssueStatusLabel('BACKLOG'), 'Backlog')
    assert.equal(getIssueStatusLabel('TODO'), 'To Do')
    assert.equal(getIssueStatusLabel('IN_PROGRESS'), 'In Progress')
    assert.equal(getIssueStatusLabel('IN_REVIEW'), 'In Review')
    assert.equal(getIssueStatusLabel('DONE'), 'Done')
    assert.equal(getIssueStatusLabel('CANCELLED'), 'Cancelled')
  })
})

describe('issue list helpers', () => {
  it('resolves member names, null assignee fallback, and unknown member IDs safely', () => {
    const memberMap = buildMemberNameMap([
      {
        userId: 'u-1',
        fullName: 'Alice Johnson',
        email: 'alice@devpulse.local',
        role: 'ADMIN',
        joinedAt: '2026-12-01T10:00:00Z',
      },
      {
        userId: 'u-2',
        fullName: 'Bob Smith',
        email: 'bob@devpulse.local',
        role: 'MEMBER',
        joinedAt: '2026-12-02T10:00:00Z',
      },
    ])

    assert.equal(resolveMemberDisplayName(memberMap, 'u-1', 'Unassigned'), 'Alice Johnson')
    assert.equal(resolveMemberDisplayName(memberMap, 'u-2', 'Unknown member'), 'Bob Smith')
    assert.equal(resolveMemberDisplayName(memberMap, null, 'Unassigned'), 'Unassigned')
    assert.equal(resolveMemberDisplayName(memberMap, undefined, 'Unassigned'), 'Unassigned')
    assert.equal(resolveMemberDisplayName(memberMap, 'u-missing', 'Unassigned'), 'Unknown member')
  })

  it('detects active issue filters while ignoring pagination/sort and blank search', () => {
    assert.equal(hasActiveIssueFilters({ page: 0, size: 20, sort: 'createdAt,DESC' }), false)
    assert.equal(hasActiveIssueFilters({ page: 2, search: '   ' }), false)
    assert.equal(hasActiveIssueFilters({ status: 'TODO' }), true)
    assert.equal(hasActiveIssueFilters({ priority: 'HIGH' }), true)
    assert.equal(hasActiveIssueFilters({ issueType: 'BUG' }), true)
    assert.equal(hasActiveIssueFilters({ assigneeId: 'u-1' }), true)
    assert.equal(hasActiveIssueFilters({ search: 'AUTH-1' }), true)
  })
})

describe('issue creation form validation and payload helpers', () => {
  it('validates required title, min/max length, description limit, type, priority, and due date', () => {
    const emptyErrors = validateCreateIssueForm({
      title: '   ',
      description: '',
      issueType: '',
      priority: '',
      assigneeId: '',
      dueDate: '',
    })
    assert.equal(emptyErrors.title, 'Issue title is required')
    assert.equal(emptyErrors.issueType, 'Issue type is required')
    assert.equal(emptyErrors.priority, 'Issue priority is required')

    const shortTitleErrors = validateCreateIssueForm({
      title: ' A ',
      description: '',
      issueType: 'TASK',
      priority: 'LOW',
      assigneeId: '',
      dueDate: '',
    })
    assert.equal(shortTitleErrors.title, 'Issue title must be between 2 and 200 characters')

    const longTitleErrors = validateCreateIssueForm({
      title: 'x'.repeat(ISSUE_TITLE_MAX_LENGTH + 1),
      description: 'd'.repeat(ISSUE_DESCRIPTION_MAX_LENGTH + 1),
      issueType: 'BUG',
      priority: 'HIGH',
      assigneeId: '',
      dueDate: '12/31/2026',
    })
    assert.equal(longTitleErrors.title, 'Issue title must be between 2 and 200 characters')
    assert.equal(longTitleErrors.description, 'Description must not exceed 10000 characters')
    assert.equal(longTitleErrors.dueDate, 'Due date must be in YYYY-MM-DD format')

    const validErrors = validateCreateIssueForm({
      title: '  Valid title  ',
      description: 'd'.repeat(ISSUE_DESCRIPTION_MAX_LENGTH),
      issueType: 'FEATURE',
      priority: 'CRITICAL',
      assigneeId: 'u-1',
      dueDate: '2026-12-31',
    })
    assert.deepEqual(validErrors, {})
  })

  it('builds CreateIssueRequest with trimmed title and omits empty optional fields', () => {
    const minimalPayload = buildCreateIssuePayload({
      title: '  Fix login redirect  ',
      description: '   ',
      issueType: 'BUG',
      priority: 'HIGH',
      assigneeId: '  ',
      dueDate: '',
    })

    assert.deepEqual(minimalPayload, {
      title: 'Fix login redirect',
      issueType: 'BUG',
      priority: 'HIGH',
    })
    assert.equal('description' in minimalPayload, false)
    assert.equal('assigneeId' in minimalPayload, false)
    assert.equal('dueDate' in minimalPayload, false)

    const fullPayload = buildCreateIssuePayload({
      title: '  Add sprint filter  ',
      description: '  Allow filtering by sprint  ',
      issueType: 'FEATURE',
      priority: 'MEDIUM',
      assigneeId: 'user-uuid-123',
      dueDate: '2026-12-31',
    })

    assert.deepEqual(fullPayload, {
      title: 'Add sprint filter',
      description: 'Allow filtering by sprint',
      issueType: 'FEATURE',
      priority: 'MEDIUM',
      assigneeId: 'user-uuid-123',
      dueDate: '2026-12-31',
    })
  })
})

describe('issue detail helpers and 404 normalization', () => {
  it('resolves member name and email, null assignee fallback, and unknown member fallback', () => {
    const map = buildMemberSummaryMap([
      {
        userId: 'u-1',
        fullName: 'Alice Johnson',
        email: 'alice@devpulse.local',
        role: 'ADMIN',
        joinedAt: '2026-12-01T10:00:00Z',
      },
    ])

    assert.deepEqual(resolveMemberSummary(map, 'u-1', 'Unassigned'), {
      name: 'Alice Johnson',
      email: 'alice@devpulse.local',
    })
    assert.deepEqual(resolveMemberSummary(map, null, 'Unassigned'), {
      name: 'Unassigned',
      email: null,
    })
    assert.deepEqual(resolveMemberSummary(map, 'u-missing', 'Unassigned'), {
      name: 'Unknown member',
      email: null,
    })
  })

  it('formats date-only dueDate without timezone shift and validates label colors', () => {
    assert.equal(formatIssueDueDate('2026-12-31'), 'Dec 31, 2026')
    assert.equal(formatIssueDueDate('2026-01-01'), 'Jan 1, 2026')
    assert.equal(formatIssueDueDate(null), 'No due date')
    assert.equal(formatIssueDueDate('invalid'), '—')

    assert.equal(formatIssueTimestamp(null), '—')
    assert.equal(formatIssueTimestamp('bad-date'), '—')
    assert.notEqual(formatIssueTimestamp('2026-12-06T10:00:00Z'), '—')

    assert.equal(getSafeLabelColor('#e11d48'), '#e11d48')
    assert.equal(getSafeLabelColor('red'), null)
    assert.equal(getSafeLabelColor(null), null)
  })

  it('normalizes 404 not found when fetching a missing issue', async () => {
    resetApiAuthState()
    setApiAccessToken('valid-access-token')
    const originalAdapter = apiClient.defaults.adapter
    apiClient.defaults.adapter = (async (config) => {
      throw makeAxiosError(config, 404, {
        error: 'not_found',
        message: 'Issue not found',
        details: {},
      })
    }) as AxiosAdapter

    let err404: unknown
    try {
      await apiClient.get('/api/v1/workspaces/ws-1/projects/proj-1/issues/missing-id')
    } catch (e) {
      err404 = e
    } finally {
      apiClient.defaults.adapter = originalAdapter
    }

    const normalized = normalizeApiError(err404)
    assert.equal(normalized.status, 404)
    assert.equal(normalized.code, 'not_found')
    assert.equal(normalized.message, 'Issue not found')
  })
})

describe('issue edit form helpers', () => {
  const baseIssue: IssueResponse = {
    id: 'issue-1',
    workspaceId: 'ws-1',
    projectId: 'proj-1',
    issueKey: 'AUTH-1',
    title: 'Initial title',
    description: 'Initial description',
    issueType: 'TASK',
    status: 'TODO',
    priority: 'MEDIUM',
    reporterId: 'u-1',
    assigneeId: 'u-2',
    dueDate: '2026-12-20',
    labels: [],
    createdAt: '2026-12-06T10:00:00Z',
    updatedAt: '2026-12-06T10:00:00Z',
  }

  it('initializes edit form values from IssueResponse and detects no-change state', () => {
    const initial = getInitialUpdateIssueFormValues(baseIssue)
    assert.deepEqual(initial, {
      title: 'Initial title',
      description: 'Initial description',
      issueType: 'TASK',
      priority: 'MEDIUM',
      assigneeId: 'u-2',
      dueDate: '2026-12-20',
    })
    assert.equal(hasIssueUpdateChanges(baseIssue, initial), false)
    assert.deepEqual(buildUpdateIssuePayload(baseIssue, initial), {})

    // Trimming whitespace around unchanged title still counts as no change
    assert.equal(
      hasIssueUpdateChanges(baseIssue, { ...initial, title: '  Initial title  ' }),
      false,
    )
  })

  it('builds partial UpdateIssueRequest omitting unchanged fields and never sending null', () => {
    const initial = getInitialUpdateIssueFormValues(baseIssue)

    // Clearing description sends "" while leaving other unchanged fields omitted
    const clearedDescPayload = buildUpdateIssuePayload(baseIssue, {
      ...initial,
      description: '   ',
    })
    assert.deepEqual(clearedDescPayload, { description: '' })

    // Clearing assignee or dueDate in local state never serializes null
    const clearedAssigneeAndDatePayload = buildUpdateIssuePayload(baseIssue, {
      ...initial,
      assigneeId: '',
      dueDate: '',
    })
    assert.deepEqual(clearedAssigneeAndDatePayload, {})
    assert.equal('assigneeId' in clearedAssigneeAndDatePayload, false)
    assert.equal('dueDate' in clearedAssigneeAndDatePayload, false)

    // Updating title, type, priority, assignee, and dueDate sends only changed fields
    const updatedPayload = buildUpdateIssuePayload(baseIssue, {
      title: '  Updated title  ',
      description: 'Initial description',
      issueType: 'BUG',
      priority: 'CRITICAL',
      assigneeId: 'u-3',
      dueDate: '2026-12-31',
    })
    assert.deepEqual(updatedPayload, {
      title: 'Updated title',
      issueType: 'BUG',
      priority: 'CRITICAL',
      assigneeId: 'u-3',
      dueDate: '2026-12-31',
    })
  })

  it('allows assigning an unassigned issue and validates edit form constraints', () => {
    const unassignedIssue: IssueResponse = {
      ...baseIssue,
      description: null,
      assigneeId: null,
      dueDate: null,
    }
    const initial = getInitialUpdateIssueFormValues(unassignedIssue)
    assert.equal(initial.assigneeId, '')
    assert.equal(initial.dueDate, '')
    assert.equal(hasIssueUpdateChanges(unassignedIssue, initial), false)

    const assignedPayload = buildUpdateIssuePayload(unassignedIssue, {
      ...initial,
      assigneeId: 'u-4',
      dueDate: '2026-12-25',
    })
    assert.deepEqual(assignedPayload, {
      assigneeId: 'u-4',
      dueDate: '2026-12-25',
    })

    const errors = validateUpdateIssueForm({
      ...initial,
      title: 'A',
      description: 'x'.repeat(ISSUE_DESCRIPTION_MAX_LENGTH + 1),
    })
    assert.equal(errors.title, 'Issue title must be between 2 and 200 characters')
    assert.equal(errors.description, 'Description must not exceed 10000 characters')
  })
})
