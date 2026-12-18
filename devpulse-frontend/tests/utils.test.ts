import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import { getInitials } from '../src/lib/utils.ts'

describe('getInitials (Phase 16.8C2)', () => {
  it('returns fallback for empty, whitespace-only, null, and undefined inputs', () => {
    assert.equal(getInitials(''), 'U')
    assert.equal(getInitials('   \t\n  '), 'U')
    assert.equal(getInitials(undefined), 'U')
    assert.equal(getInitials(null), 'U')

    assert.equal(getInitials('', 'DP'), 'DP')
    assert.equal(getInitials('   ', 'DP'), 'DP')
    assert.equal(getInitials(undefined, 'DP'), 'DP')
    assert.equal(getInitials(null, 'DP'), 'DP')
  })

  it('extracts up to two uppercase characters for single-word names', () => {
    assert.equal(getInitials('Alice'), 'AL')
    assert.equal(getInitials('a'), 'A')
    assert.equal(getInitials('  bob  '), 'BO')
    assert.equal(getInitials('Patel', 'DP'), 'PA')
  })

  it('uses first and last word initials for multi-word names', () => {
    assert.equal(getInitials('Alex Rivera'), 'AR')
    assert.equal(getInitials('Mary Jane Watson'), 'MW')
    assert.equal(getInitials('jean-luc picard'), 'JP')
  })

  it('handles leading, trailing, and repeated internal whitespace cleanly', () => {
    assert.equal(getInitials('   Alex    Rivera   '), 'AR')
    assert.equal(getInitials('  Ada   Lovelace\tByron  '), 'AB')
  })
})
