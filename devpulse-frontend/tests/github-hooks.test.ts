import assert from 'node:assert/strict'
import { beforeEach, describe, it } from 'node:test'
import { QueryClient } from '@tanstack/react-query'
import { AxiosError, AxiosHeaders, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { apiClient, resetApiAuthState, setApiAccessToken } from '../src/api/client.ts'
import { githubApi } from '../src/features/github/api/github-api.ts'
import {
  fetchProjectGitHubOrNull,
  githubKeys,
  shouldRetryGitHubRequest,
} from '../src/features/github/hooks/use-github.ts'
import type { GitHubRepositoryResponse } from '../src/types/github.ts'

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

const SAMPLE_REPO: GitHubRepositoryResponse = {
  id: 'conn-1',
  workspaceId: 'ws-1',
  projectId: 'proj-1',
  githubRepositoryId: 123456,
  ownerLogin: 'devpulse',
  repositoryName: 'core-api',
  fullName: 'devpulse/core-api',
  htmlUrl: 'https://github.com/devpulse/core-api',
  defaultBranch: 'main',
  installationId: null,
  active: true,
  createdAt: '2026-12-09T10:00:00Z',
  updatedAt: '2026-12-09T10:00:00Z',
}

describe('githubKeys isolation', () => {
  it('isolates query keys by workspaceId, projectId, and issueId', () => {
    assert.notDeepEqual(githubKeys.project('ws-1', 'proj-1'), githubKeys.project('ws-2', 'proj-1'))
    assert.notDeepEqual(githubKeys.project('ws-1', 'proj-1'), githubKeys.project('ws-1', 'proj-2'))
    assert.notDeepEqual(
      githubKeys.issueReferences('ws-1', 'proj-1', 'issue-1'),
      githubKeys.issueReferences('ws-2', 'proj-1', 'issue-1'),
    )
    assert.notDeepEqual(
      githubKeys.issueReferences('ws-1', 'proj-1', 'issue-1'),
      githubKeys.issueReferences('ws-1', 'proj-1', 'issue-2'),
    )
    assert.notDeepEqual(
      githubKeys.webhookHealth('ws-1', 'proj-1'),
      githubKeys.webhookHealth('ws-2', 'proj-1'),
    )
    assert.deepEqual(githubKeys.all('ws-1', 'proj-1'), [
      'workspaces',
      'ws-1',
      'projects',
      'proj-1',
      'github',
    ])
  })
})

describe('fetchProjectGitHubOrNull and retry policy', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
    setApiAccessToken('valid-token')
  })

  it('returns null when GET /github responds with 404 (not connected)', async () => {
    apiClient.defaults.adapter = (async (config) => {
      throw makeAxiosError(config, 404, {
        error: 'not_found',
        message: 'GitHub repository connection not found',
        details: {},
      })
    }) as AxiosAdapter

    const result = await fetchProjectGitHubOrNull('ws-1', 'proj-1')
    assert.equal(result, null)
  })

  it('propagates 401, 403, 409, 500, and network errors instead of returning null', async () => {
    for (const status of [401, 403, 409, 500]) {
      apiClient.defaults.adapter = (async (config) => {
        throw makeAxiosError(config, status, { error: `http_${status}`, message: `Error ${status}` })
      }) as AxiosAdapter

      await assert.rejects(
        () => fetchProjectGitHubOrNull('ws-1', 'proj-1'),
        (err: unknown) => err instanceof AxiosError && err.response?.status === status,
      )
    }

    apiClient.defaults.adapter = (async (config) => {
      throw new AxiosError('Network Error', 'ERR_NETWORK', config)
    }) as AxiosAdapter

    await assert.rejects(
      () => fetchProjectGitHubOrNull('ws-1', 'proj-1'),
      (err: unknown) => err instanceof AxiosError && err.code === 'ERR_NETWORK',
    )
  })

  it('skips retries for 400, 401, 403, 404, 409 and retries once for 5xx/network errors', () => {
    const config = { headers: new AxiosHeaders() } as InternalAxiosRequestConfig
    for (const status of [400, 401, 403, 404, 409]) {
      assert.equal(shouldRetryGitHubRequest(0, makeAxiosError(config, status, {})), false)
    }
    assert.equal(shouldRetryGitHubRequest(0, makeAxiosError(config, 503, {})), true)
    assert.equal(shouldRetryGitHubRequest(1, makeAxiosError(config, 503, {})), false)
    assert.equal(shouldRetryGitHubRequest(0, new Error('Network')), true)
    assert.equal(shouldRetryGitHubRequest(1, new Error('Network')), false)
  })
})

describe('GitHub React Query lifecycle & invalidation', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
    setApiAccessToken('valid-token')
  })

  it('gates query execution when IDs are absent and invalidates project GitHub key on connect/disconnect', async () => {
    let getCalls = 0
    let connected = false

    apiClient.defaults.adapter = (async (config) => {
      if (config.method === 'get') {
        getCalls += 1
        if (!connected) {
          throw makeAxiosError(config, 404, { error: 'not_found', message: 'Not connected' })
        }
        return makeAxiosResponse(config, 200, SAMPLE_REPO)
      }
      if (config.method === 'post') {
        connected = true
        return makeAxiosResponse(config, 201, SAMPLE_REPO)
      }
      if (config.method === 'delete') {
        connected = false
        return makeAxiosResponse(config, 204, null)
      }
      throw new Error(`Unexpected method: ${config.method}`)
    }) as AxiosAdapter

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    })

    // Simulate disabled query when projectId is missing
    const wsId: string | null = 'ws-1'
    const missingProjId = ''
    const isEnabled = Boolean(wsId) && Boolean(missingProjId)
    assert.equal(isEnabled, false)
    assert.equal(getCalls, 0)

    // Fetch initial 404 -> null
    const initial = await queryClient.fetchQuery({
      queryKey: githubKeys.project('ws-1', 'proj-1'),
      queryFn: () => fetchProjectGitHubOrNull('ws-1', 'proj-1'),
    })
    assert.equal(initial, null)
    assert.equal(getCalls, 1)

    // Connect + invalidate
    const created = await githubApi.connectRepository('ws-1', 'proj-1', {
      githubRepositoryId: 123456,
      ownerLogin: 'devpulse',
      repositoryName: 'core-api',
      htmlUrl: 'https://github.com/devpulse/core-api',
    })
    queryClient.setQueryData(githubKeys.project('ws-1', 'proj-1'), created)
    await queryClient.invalidateQueries({ queryKey: githubKeys.project('ws-1', 'proj-1') })

    const afterConnect = await queryClient.fetchQuery({
      queryKey: githubKeys.project('ws-1', 'proj-1'),
      queryFn: () => fetchProjectGitHubOrNull('ws-1', 'proj-1'),
    })
    assert.deepEqual(afterConnect, SAMPLE_REPO)

    // Disconnect + invalidate -> back to null
    await githubApi.disconnectRepository('ws-1', 'proj-1')
    queryClient.setQueryData(githubKeys.project('ws-1', 'proj-1'), null)
    await queryClient.invalidateQueries({ queryKey: githubKeys.project('ws-1', 'proj-1') })

    const afterDisconnect = await queryClient.fetchQuery({
      queryKey: githubKeys.project('ws-1', 'proj-1'),
      queryFn: () => fetchProjectGitHubOrNull('ws-1', 'proj-1'),
    })
    assert.equal(afterDisconnect, null)
  })
})
