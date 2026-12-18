import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import { resolvePostLoginRedirect } from '../src/features/auth/lib/login-redirect.ts'

describe('resolvePostLoginRedirect (Phase 16.8C1)', () => {
  it('redirects to valid internal from destination (object and string)', () => {
    assert.equal(
      resolvePostLoginRedirect({ from: { pathname: '/workspaces/123/issues' } }),
      '/workspaces/123/issues',
    )
    assert.equal(
      resolvePostLoginRedirect({ from: '/notifications' }),
      '/notifications',
    )
  })

  it('preserves query parameters and hash on internal destinations', () => {
    assert.equal(
      resolvePostLoginRedirect({
        from: {
          pathname: '/workspaces/123/issues',
          search: '?status=IN_PROGRESS&page=2',
          hash: '#issue-42',
        },
      }),
      '/workspaces/123/issues?status=IN_PROGRESS&page=2#issue-42',
    )

    assert.equal(
      resolvePostLoginRedirect({
        from: '/workspaces/123/sprints?sprint=active#board',
      }),
      '/workspaces/123/sprints?sprint=active#board',
    )
  })

  it('falls back to /workspaces when redirect state is missing', () => {
    assert.equal(resolvePostLoginRedirect(undefined), '/workspaces')
    assert.equal(resolvePostLoginRedirect(null), '/workspaces')
    assert.equal(resolvePostLoginRedirect({}), '/workspaces')
    assert.equal(resolvePostLoginRedirect({ from: undefined }), '/workspaces')
    assert.equal(resolvePostLoginRedirect({ from: null }), '/workspaces')
  })

  it('rejects external, protocol-relative, auth-loop, and malformed redirect states', () => {
    const unsafeInputs: unknown[] = [
      { from: 'https://evil.example/phish' },
      { from: 'http://evil.example/phish' },
      { from: '//evil.example/phish' },
      { from: '/\\evil.example/phish' },
      { from: 'javascript:alert(1)' },
      { from: 'workspaces/no-leading-slash' },
      { from: '/login' },
      { from: '/register' },
      { from: '/workspaces\r\nLocation: https://evil.example' },
      { from: { pathname: 'https://evil.example' } },
      { from: { pathname: '//evil.example' } },
      { from: { pathname: '/login', search: '?next=/workspaces' } },
      { from: { pathname: 123 } },
      { from: 42 },
      'not-an-object',
    ]

    for (const input of unsafeInputs) {
      assert.equal(resolvePostLoginRedirect(input), '/workspaces')
    }
  })
})
