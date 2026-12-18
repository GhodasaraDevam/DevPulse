import assert from 'node:assert/strict'
import { after, before, beforeEach, describe, it } from 'node:test'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { rolldown } from 'rolldown'
import type {
  CreateSprintRequest,
  SprintPageResponse,
  SprintResponse,
  UpdateSprintRequest,
} from '../src/types/sprint.ts'
import type { IssuePageResponse } from '../src/types/issue.ts'

interface SprintTestBundle {
  apiClient: typeof import('../src/api/client.ts').apiClient
  resetApiAuthState: typeof import('../src/api/client.ts').resetApiAuthState
  setApiAccessToken: typeof import('../src/api/client.ts').setApiAccessToken
  normalizeApiError: typeof import('../src/lib/api-error.ts').normalizeApiError
  sprintApi: typeof import('../src/features/sprints/api/sprint-api.ts').sprintApi
  buildSprintListQueryParams: typeof import('../src/features/sprints/api/sprint-api.ts').buildSprintListQueryParams
  buildSprintIssueListQueryParams: typeof import('../src/features/sprints/api/sprint-api.ts').buildSprintIssueListQueryParams
  sprintKeys: typeof import('../src/features/sprints/lib/sprint-query-keys.ts').sprintKeys
  getSprintMutationInvalidationKeys: typeof import('../src/features/sprints/lib/sprint-query-keys.ts').getSprintMutationInvalidationKeys
  getSprintIssueMutationInvalidationKeys: typeof import('../src/features/sprints/lib/sprint-query-keys.ts').getSprintIssueMutationInvalidationKeys
  invalidateSprintQueries: typeof import('../src/features/sprints/lib/sprint-query-keys.ts').invalidateSprintQueries
}

let bundleMod: SprintTestBundle
let tempDir: string | null = null

async function loadSprintBundle(): Promise<SprintTestBundle> {
  const cacheRoot = path.join(process.cwd(), 'node_modules/.cache')
  mkdirSync(cacheRoot, { recursive: true })
  tempDir = mkdtempSync(path.join(cacheRoot, 'sprint-api-test-'))

  const entryFile = path.join(tempDir, 'entry.ts')
  const clientPath = new URL('../src/api/client.ts', import.meta.url).pathname
  const errorPath = new URL('../src/lib/api-error.ts', import.meta.url).pathname
  const sprintApiPath = new URL('../src/features/sprints/api/sprint-api.ts', import.meta.url).pathname
  const queryKeysPath = new URL(
    '../src/features/sprints/lib/sprint-query-keys.ts',
    import.meta.url,
  ).pathname

  writeFileSync(
    entryFile,
    [
      `export { apiClient, resetApiAuthState, setApiAccessToken } from ${JSON.stringify(clientPath)}`,
      `export { normalizeApiError } from ${JSON.stringify(errorPath)}`,
      `export { sprintApi, buildSprintListQueryParams, buildSprintIssueListQueryParams } from ${JSON.stringify(sprintApiPath)}`,
      `export { sprintKeys, getSprintMutationInvalidationKeys, getSprintIssueMutationInvalidationKeys, invalidateSprintQueries } from ${JSON.stringify(queryKeysPath)}`,
    ].join('\n'),
    'utf8',
  )

  const bundle = await rolldown({
    input: entryFile,
    external: ['axios'],
  })

  try {
    const { output } = await bundle.generate({ format: 'esm' })
    const outFile = path.join(tempDir, 'sprint-bundle.mjs')
    writeFileSync(outFile, output[0].code, 'utf8')
    return (await import(pathToFileURL(outFile).href)) as SprintTestBundle
  } finally {
    await bundle.close()
  }
}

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

const sampleSprint: SprintResponse = {
  id: 'sprint-1',
  workspaceId: 'ws-1',
  projectId: 'proj-1',
  name: 'Sprint 14',
  goal: 'Deliver sprint foundation',
  startDate: '2026-12-01',
  endDate: '2026-12-14',
  status: 'PLANNED',
  issueCount: 2,
  createdAt: '2026-12-01T10:00:00Z',
  updatedAt: '2026-12-01T10:00:00Z',
}

describe('sprint API client and query keys (Phase 16.9B)', () => {
  let originalAdapter: AxiosAdapter | typeof bundleMod.apiClient.defaults.adapter

  before(async () => {
    bundleMod = await loadSprintBundle()
    originalAdapter = bundleMod.apiClient.defaults.adapter
  })

  after(() => {
    bundleMod.apiClient.defaults.adapter = originalAdapter
    if (tempDir) {
      rmSync(tempDir, { recursive: true, force: true })
      tempDir = null
    }
  })

  beforeEach(() => {
    bundleMod.resetApiAuthState()
    bundleMod.apiClient.defaults.adapter = originalAdapter
    bundleMod.setApiAccessToken('valid-access-token')
  })

  it('lists sprints with default and filtered pagination parameters', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedParams: unknown

    const pagePayload: SprintPageResponse = {
      content: [sampleSprint],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    }

    bundleMod.apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedParams = config.params
      return makeAxiosResponse(config, 200, pagePayload)
    }) as AxiosAdapter

    const res = await bundleMod.sprintApi.list('ws/1', 'proj 1', {
      status: 'ACTIVE',
      page: 1,
      size: 10,
      sort: 'endDate,ASC',
    })

    assert.equal(capturedMethod, 'get')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws%2F1/projects/proj%201/sprints')
    assert.deepEqual(capturedParams, {
      page: 1,
      size: 10,
      sort: 'endDate,ASC',
      status: 'ACTIVE',
    })
    assert.equal(res.content[0]?.id, 'sprint-1')

    assert.deepEqual(bundleMod.buildSprintListQueryParams(), {
      page: 0,
      size: 20,
      sort: 'startDate,DESC',
    })
  })

  it('fetches, creates, updates, starts, completes, and deletes sprints using exact URLs and methods', async () => {
    const calls: Array<{ method?: string; url?: string; data?: unknown }> = []

    bundleMod.apiClient.defaults.adapter = (async (config) => {
      calls.push({
        method: config.method,
        url: config.url,
        data: config.data ? JSON.parse(String(config.data)) : undefined,
      })
      if (config.method === 'delete') {
        return makeAxiosResponse(config, 204, '')
      }
      if (config.method === 'post') {
        return makeAxiosResponse(config, 201, sampleSprint)
      }
      return makeAxiosResponse(config, 200, sampleSprint)
    }) as AxiosAdapter

    const createReq: CreateSprintRequest = {
      name: 'Sprint 14',
      goal: 'Deliver sprint foundation',
      startDate: '2026-12-01',
      endDate: '2026-12-14',
    }
    const updateReq: UpdateSprintRequest = { name: 'Sprint 14 Updated' }

    await bundleMod.sprintApi.get('ws-1', 'proj-1', 'sprint-1')
    await bundleMod.sprintApi.create('ws-1', 'proj-1', createReq)
    await bundleMod.sprintApi.update('ws-1', 'proj-1', 'sprint-1', updateReq)
    await bundleMod.sprintApi.start('ws-1', 'proj-1', 'sprint-1')
    await bundleMod.sprintApi.complete('ws-1', 'proj-1', 'sprint-1')
    const deleteResult = await bundleMod.sprintApi.delete('ws-1', 'proj-1', 'sprint-1')

    assert.equal(deleteResult, undefined)
    assert.deepEqual(
      calls.map((c) => [c.method, c.url]),
      [
        ['get', '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sprint-1'],
        ['post', '/api/v1/workspaces/ws-1/projects/proj-1/sprints'],
        ['patch', '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sprint-1'],
        ['patch', '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sprint-1/start'],
        ['patch', '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sprint-1/complete'],
        ['delete', '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sprint-1'],
      ],
    )
    assert.deepEqual(calls[1]?.data, createReq)
    assert.deepEqual(calls[2]?.data, updateReq)
  })

  it('lists sprint issues and handles 201/204 empty responses for addIssue and removeIssue', async () => {
    const calls: Array<{ method?: string; url?: string; params?: unknown }> = []

    const emptyIssuePage: IssuePageResponse = {
      content: [],
      page: 0,
      size: 20,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
    }

    bundleMod.apiClient.defaults.adapter = (async (config) => {
      calls.push({ method: config.method, url: config.url, params: config.params })
      if (config.method === 'get') {
        return makeAxiosResponse(config, 200, emptyIssuePage)
      }
      if (config.method === 'post') {
        return makeAxiosResponse(config, 201, '')
      }
      return makeAxiosResponse(config, 204, '')
    }) as AxiosAdapter

    const issuesRes = await bundleMod.sprintApi.listIssues('ws-1', 'proj-1', 'sprint-1', {
      page: 0,
      size: 15,
    })
    const addRes = await bundleMod.sprintApi.addIssue('ws-1', 'proj-1', 'sprint-1', 'issue-1')
    const removeRes = await bundleMod.sprintApi.removeIssue('ws-1', 'proj-1', 'sprint-1', 'issue-1')

    assert.equal(issuesRes.totalElements, 0)
    assert.equal(addRes, undefined)
    assert.equal(removeRes, undefined)
    assert.deepEqual(calls, [
      {
        method: 'get',
        url: '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sprint-1/issues',
        params: { page: 0, size: 15, sort: 'addedAt,DESC' },
      },
      {
        method: 'post',
        url: '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sprint-1/issues/issue-1',
        params: undefined,
      },
      {
        method: 'delete',
        url: '/api/v1/workspaces/ws-1/projects/proj-1/sprints/sprint-1/issues/issue-1',
        params: undefined,
      },
    ])
  })

  it('surfaces 400, 403, 404, and 409 API errors without swallowing them', async () => {
    for (const [status, code, message] of [
      [400, 'validation_error', 'Request validation failed'],
      [403, 'forbidden', 'Insufficient workspace permissions'],
      [404, 'not_found', 'Sprint not found'],
      [409, 'conflict', 'Another sprint is already active in this project'],
    ] as const) {
      bundleMod.apiClient.defaults.adapter = (async (config) => {
        throw makeAxiosError(config, status, { code, message })
      }) as AxiosAdapter

      await assert.rejects(
        () => bundleMod.sprintApi.start('ws-1', 'proj-1', 'sprint-1'),
        (err: unknown) => {
          const normalized = bundleMod.normalizeApiError(err)
          assert.equal(normalized.status, status)
          assert.equal(normalized.message, message)
          return true
        },
      )
    }
  })

  it('produces stable hierarchical query keys isolated by workspace, project, and sprint', async () => {
    const {
      sprintKeys,
      getSprintMutationInvalidationKeys,
      getSprintIssueMutationInvalidationKeys,
      invalidateSprintQueries,
    } = bundleMod

    assert.deepEqual(sprintKeys.all('ws-1', 'proj-1'), [
      'workspaces',
      'ws-1',
      'projects',
      'proj-1',
      'sprints',
    ])
    assert.notDeepEqual(sprintKeys.all('ws-1', 'proj-1'), sprintKeys.all('ws-2', 'proj-1'))
    assert.notDeepEqual(sprintKeys.all('ws-1', 'proj-1'), sprintKeys.all('ws-1', 'proj-2'))

    assert.deepEqual(sprintKeys.detail('ws-1', 'proj-1', 'sp-1'), [
      'workspaces',
      'ws-1',
      'projects',
      'proj-1',
      'sprints',
      'detail',
      'sp-1',
    ])
    assert.deepEqual(sprintKeys.issuesList('ws-1', 'proj-1', 'sp-1', { page: 0, size: 20 }), [
      'workspaces',
      'ws-1',
      'projects',
      'proj-1',
      'sprints',
      'sp-1',
      'issues',
      'list',
      { page: 0, size: 20 },
    ])

    const invalidated: Array<readonly unknown[]> = []
    await invalidateSprintQueries(
      {
        invalidateQueries: ({ queryKey }) => {
          invalidated.push(queryKey)
        },
      },
      getSprintMutationInvalidationKeys('ws-1', 'proj-1', 'sp-1'),
    )
    assert.deepEqual(invalidated, [
      ['workspaces', 'ws-1', 'projects', 'proj-1', 'sprints', 'list'],
      ['workspaces', 'ws-1', 'projects', 'proj-1', 'sprints', 'assigned-issue-ids'],
      ['workspaces', 'ws-1', 'projects', 'proj-1', 'sprints', 'detail', 'sp-1'],
    ])

    const issueInvalidation = getSprintIssueMutationInvalidationKeys('ws-1', 'proj-1', 'sp-1', 'iss-9')
    assert.deepEqual(issueInvalidation, [
      ['workspaces', 'ws-1', 'projects', 'proj-1', 'sprints', 'list'],
      ['workspaces', 'ws-1', 'projects', 'proj-1', 'sprints', 'assigned-issue-ids'],
      ['workspaces', 'ws-1', 'projects', 'proj-1', 'sprints', 'detail', 'sp-1'],
      ['workspaces', 'ws-1', 'projects', 'proj-1', 'sprints', 'sp-1', 'issues'],
      ['workspaces', 'ws-1', 'projects', 'proj-1', 'issues', 'detail', 'iss-9'],
      ['workspaces', 'ws-1', 'projects', 'proj-1', 'issues', 'iss-9', 'activities'],
    ])
  })
})
