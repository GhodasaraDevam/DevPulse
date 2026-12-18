import assert from 'node:assert/strict'
import { beforeEach, describe, it } from 'node:test'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { apiClient, resetApiAuthState, setApiAccessToken } from '../src/api/client.ts'
import { githubApi } from '../src/features/github/api/github-api.ts'
import { normalizeApiError } from '../src/lib/api-error.ts'
import type {
  ConnectGitHubRepositoryRequest,
  GitHubRepositoryResponse,
} from '../src/types/github.ts'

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

const SAMPLE_RESPONSE: GitHubRepositoryResponse = {
  id: 'conn-1',
  workspaceId: 'ws-1',
  projectId: 'proj-1',
  githubRepositoryId: 123456,
  ownerLogin: 'devpulse',
  repositoryName: 'core-api',
  fullName: 'devpulse/core-api',
  htmlUrl: 'https://github.com/devpulse/core-api',
  defaultBranch: 'main',
  installationId: 98765,
  active: true,
  createdAt: '2026-12-09T10:00:00Z',
  updatedAt: '2026-12-09T10:00:00Z',
}

describe('githubApi contract via apiClient', () => {
  const originalAdapter = apiClient.defaults.adapter

  beforeEach(() => {
    resetApiAuthState()
    apiClient.defaults.adapter = originalAdapter
    setApiAccessToken('valid-token')
  })

  it('fetches repository via GET /api/v1/workspaces/{workspaceId}/projects/{projectId}/github', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedAuth: unknown

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedAuth = config.headers.Authorization
      return makeAxiosResponse(config, 200, SAMPLE_RESPONSE)
    }) as AxiosAdapter

    const result = await githubApi.getRepository('ws/1', 'proj 1')

    assert.equal(capturedMethod, 'get')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws%2F1/projects/proj%201/github')
    assert.equal(capturedAuth, 'Bearer valid-token')
    assert.deepEqual(result, SAMPLE_RESPONSE)
  })

  it('connects repository via POST and forwards payload cleanly', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined
    let capturedBody: ConnectGitHubRepositoryRequest | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      capturedBody = JSON.parse(config.data as string) as ConnectGitHubRepositoryRequest
      return makeAxiosResponse(config, 201, SAMPLE_RESPONSE)
    }) as AxiosAdapter

    const payload: ConnectGitHubRepositoryRequest = {
      githubRepositoryId: 123456,
      ownerLogin: 'devpulse',
      repositoryName: 'core-api',
      htmlUrl: 'https://github.com/devpulse/core-api',
      defaultBranch: 'main',
      installationId: 98765,
    }

    const result = await githubApi.connectRepository('ws-1', 'proj-1', payload)

    assert.equal(capturedMethod, 'post')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws-1/projects/proj-1/github')
    assert.deepEqual(capturedBody, payload)
    assert.deepEqual(result, SAMPLE_RESPONSE)
  })

  it('disconnects repository via DELETE and resolves on 204', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      return makeAxiosResponse(config, 204, null)
    }) as AxiosAdapter

    const result = await githubApi.disconnectRepository('ws-1', 'proj-1')

    assert.equal(capturedMethod, 'delete')
    assert.equal(capturedUrl, '/api/v1/workspaces/ws-1/projects/proj-1/github')
    assert.equal(result, undefined)
  })

  it('lists issue GitHub references via GET .../issues/{issueId}/github-references', async () => {
    let capturedMethod: string | undefined
    let capturedUrl: string | undefined

    const sampleRefs = {
      items: [
        {
          id: 'ref-1',
          referenceType: 'PULL_REQUEST',
          externalId: '42',
          title: 'CORE-15 implement API',
          url: 'https://github.com/devpulse/core-api/pull/42',
          authorLogin: 'dev-alice',
          state: 'merged',
          headSha: 'abc1234',
          createdAt: '2026-12-12T10:00:00Z',
          updatedAt: '2026-12-12T10:05:00Z',
        },
      ],
    }

    apiClient.defaults.adapter = (async (config) => {
      capturedMethod = config.method
      capturedUrl = config.url
      return makeAxiosResponse(config, 200, sampleRefs)
    }) as AxiosAdapter

    const result = await githubApi.listIssueReferences('ws-1', 'proj-1', 'issue-1')

    assert.equal(capturedMethod, 'get')
    assert.equal(
      capturedUrl,
      '/api/v1/workspaces/ws-1/projects/proj-1/issues/issue-1/github-references',
    )
    assert.deepEqual(result, sampleRefs)
  })

  it('fetches webhook health and retries failed delivery via expected endpoints', async () => {
    const requests: Array<{ method?: string; url?: string }> = []
    const sampleHealth = {
      connected: true,
      totalDeliveries: 3,
      countsByStatus: { RECEIVED: 0, PROCESSING: 0, PROCESSED: 2, FAILED: 1 },
      lastReceivedAt: '2026-12-12T10:00:00Z',
      lastProcessedAt: '2026-12-12T09:55:00Z',
      recentFailures: [],
    }
    const sampleRetry = {
      deliveryId: 'deliv-1',
      githubDeliveryId: 'gh-deliv-1',
      status: 'RECEIVED',
      previousAttempts: 5,
      retryAuditId: 'audit-1',
      requestedAt: '2026-12-12T10:05:00Z',
    }

    apiClient.defaults.adapter = (async (config) => {
      requests.push({ method: config.method, url: config.url })
      if (config.url?.endsWith('/webhook-health')) {
        return makeAxiosResponse(config, 200, sampleHealth)
      }
      return makeAxiosResponse(config, 200, sampleRetry)
    }) as AxiosAdapter

    const health = await githubApi.getWebhookHealth('ws-1', 'proj-1')
    const retry = await githubApi.retryWebhookDelivery('ws-1', 'proj-1', 'deliv/1')

    assert.deepEqual(requests, [
      { method: 'get', url: '/api/v1/workspaces/ws-1/projects/proj-1/github/webhook-health' },
      {
        method: 'post',
        url: '/api/v1/workspaces/ws-1/projects/proj-1/github/deliveries/deliv%2F1/retry',
      },
    ])
    assert.deepEqual(health, sampleHealth)
    assert.deepEqual(retry, sampleRetry)
  })

  it('preserves 400, 403, 404, and 409 errors for normalization', async () => {
    const cases = [
      { status: 400, error: 'validation_error', message: 'Request validation failed' },
      { status: 403, error: 'forbidden', message: 'Insufficient workspace permissions' },
      { status: 404, error: 'not_found', message: 'GitHub repository connection not found' },
      { status: 409, error: 'conflict', message: 'Project already has a connected GitHub repository' },
    ]

    for (const c of cases) {
      apiClient.defaults.adapter = (async (config) => {
        throw makeAxiosError(config, c.status, {
          error: c.error,
          message: c.message,
          details: {},
        })
      }) as AxiosAdapter

      let caught: unknown
      try {
        await githubApi.getRepository('ws-1', 'proj-1')
      } catch (err) {
        caught = err
      }

      const normalized = normalizeApiError(caught)
      assert.equal(normalized.status, c.status)
      assert.equal(normalized.code, c.error)
      assert.equal(normalized.message, c.message)
    }
  })
})
