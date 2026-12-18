import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import {
  validateConnectGitHubForm,
  type ConnectGitHubFormValues,
} from '../src/features/github/lib/github-form-validation.ts'

function makeValues(overrides: Partial<ConnectGitHubFormValues> = {}): ConnectGitHubFormValues {
  return {
    githubRepositoryId: '123456',
    ownerLogin: 'devpulse',
    repositoryName: 'core-api',
    htmlUrl: 'https://github.com/devpulse/core-api',
    defaultBranch: 'main',
    installationId: '98765',
    ...overrides,
  }
}

describe('validateConnectGitHubForm', () => {
  it('accepts valid required and optional fields and builds normalized payload', () => {
    const result = validateConnectGitHubForm(
      makeValues({
        githubRepositoryId: ' 123456 ',
        ownerLogin: ' devpulse ',
        repositoryName: ' core-api ',
        htmlUrl: ' https://github.com/devpulse/core-api/ ',
        defaultBranch: ' main ',
        installationId: ' 98765 ',
      }),
    )

    assert.deepEqual(result.errors, {})
    assert.deepEqual(result.payload, {
      githubRepositoryId: 123456,
      ownerLogin: 'devpulse',
      repositoryName: 'core-api',
      htmlUrl: 'https://github.com/devpulse/core-api/',
      defaultBranch: 'main',
      installationId: 98765,
    })
  })

  it('omits optional fields when left blank', () => {
    const result = validateConnectGitHubForm(
      makeValues({
        defaultBranch: '   ',
        installationId: '',
      }),
    )

    assert.deepEqual(result.errors, {})
    assert.deepEqual(result.payload, {
      githubRepositoryId: 123456,
      ownerLogin: 'devpulse',
      repositoryName: 'core-api',
      htmlUrl: 'https://github.com/devpulse/core-api',
    })
  })

  it('requires githubRepositoryId, ownerLogin, repositoryName, and htmlUrl', () => {
    const result = validateConnectGitHubForm({
      githubRepositoryId: '',
      ownerLogin: ' ',
      repositoryName: '',
      htmlUrl: '',
      defaultBranch: '',
      installationId: '',
    })

    assert.equal(result.payload, null)
    assert.equal(result.errors.githubRepositoryId, 'GitHub repository ID is required')
    assert.equal(result.errors.ownerLogin, 'Owner login is required')
    assert.equal(result.errors.repositoryName, 'Repository name is required')
    assert.equal(result.errors.htmlUrl, 'Repository URL is required')
  })

  it('rejects non-positive and non-integer githubRepositoryId and installationId values', () => {
    for (const badInt of ['0', '-5', '12.5', 'abc', '1e4']) {
      const result = validateConnectGitHubForm(
        makeValues({
          githubRepositoryId: badInt,
          installationId: badInt,
        }),
      )
      assert.equal(result.payload, null)
      assert.equal(
        result.errors.githubRepositoryId,
        'GitHub repository ID must be a positive integer',
      )
      assert.equal(result.errors.installationId, 'Installation ID must be a positive integer')
    }
  })

  it('rejects invalid GitHub repository URL shapes', () => {
    const invalidUrls = [
      'http://github.com/devpulse/core-api',
      'https://gitlab.com/devpulse/core-api',
      'https://github.com/devpulse',
      'https://github.com/devpulse/core-api/issues',
      'not-a-url',
    ]

    for (const htmlUrl of invalidUrls) {
      const result = validateConnectGitHubForm(makeValues({ htmlUrl }))
      assert.equal(result.payload, null)
      assert.equal(
        result.errors.htmlUrl,
        'Repository URL must match https://github.com/<owner>/<repo>',
      )
    }
  })

  it('enforces owner/repository consistency between URL and entered metadata, ignoring trailing slash', () => {
    const ownerMismatch = validateConnectGitHubForm(
      makeValues({
        ownerLogin: 'devpulse',
        repositoryName: 'core-api',
        htmlUrl: 'https://github.com/other-org/core-api',
      }),
    )
    assert.equal(ownerMismatch.payload, null)
    assert.equal(
      ownerMismatch.errors.htmlUrl,
      'Repository URL owner and name must match the entered owner login and repository name',
    )

    const repoMismatch = validateConnectGitHubForm(
      makeValues({
        ownerLogin: 'devpulse',
        repositoryName: 'core-api',
        htmlUrl: 'https://github.com/devpulse/other-repo/',
      }),
    )
    assert.equal(repoMismatch.payload, null)
    assert.equal(
      repoMismatch.errors.htmlUrl,
      'Repository URL owner and name must match the entered owner login and repository name',
    )
  })
})
