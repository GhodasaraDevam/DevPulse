import { describe, expect, it } from 'vitest'
import {
  canCreateDefect,
  canSeeInternalQaComments,
  getPermittedTransitions,
} from '../features/defects/lib/defect-transitions'
import type { DefectResponse } from '../types/defect'

function makeDefect(overrides: Partial<DefectResponse> = {}): DefectResponse {
  return {
    id: 'd1',
    workspaceId: 'ws1',
    projectId: 'p1',
    defectKey: 'PRJ-DEF-1',
    title: 'Login error',
    description: null,
    module: 'Auth',
    environment: 'STAGING',
    environmentDetails: null,
    foundInBuild: '1.0.0',
    fixedInBuild: null,
    stepsToReproduce: '1. Open login',
    expectedResult: '200 OK',
    actualResult: '500 Error',
    severity: 'BLOCKER',
    priority: 'HIGH',
    status: 'NEW',
    resolutionType: null,
    proposedResolutionType: null,
    resolutionNotes: null,
    reopenReason: null,
    reopenCount: 0,
    reporterId: 'rep-1',
    reporterNameSnapshot: 'Reporter',
    assigneeId: 'dev-1',
    qaOwnerId: 'qa-1',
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
    createdAt: '2026-12-26T00:00:00Z',
    updatedAt: '2026-12-26T00:00:00Z',
    ...overrides,
  }
}

describe('defect-transitions', () => {
  it('never offers RESOLVED -> CLOSED and blocks self-verification even for ADMIN', () => {
    const resolvedByAdmin = makeDefect({ status: 'RESOLVED', lastResolvedById: 'admin-1' })
    const res = getPermittedTransitions(resolvedByAdmin, 'ADMIN', 'admin-1')
    expect(res.options.map((o) => o.target)).not.toContain('CLOSED')
    expect(res.options.map((o) => o.target)).not.toContain('VERIFIED')
    expect(res.blockedReasons.join(' ')).toContain('RESOLVED → CLOSED')
    expect(res.blockedReasons.join(' ')).toContain('Separation of duties')
  })

  it('allows independent QA verification on RESOLVED and closing on VERIFIED', () => {
    const resolved = makeDefect({ status: 'RESOLVED', lastResolvedById: 'dev-1' })
    const qaRes = getPermittedTransitions(resolved, 'QA', 'qa-1')
    expect(qaRes.options.map((o) => o.target)).toEqual(['VERIFIED', 'REOPENED'])

    const verified = makeDefect({ status: 'VERIFIED' })
    const closeRes = getPermittedTransitions(verified, 'QA', 'qa-1')
    expect(closeRes.options.map((o) => o.target)).toEqual(['CLOSED', 'REOPENED'])
  })

  it('blocks proposer from confirming PENDING_QA_REVIEW', () => {
    const pending = makeDefect({
      status: 'PENDING_QA_REVIEW',
      proposedResolutionType: 'CANNOT_REPRODUCE',
      proposedResolutionById: 'qa-lead-1',
    })
    const selfRes = getPermittedTransitions(pending, 'QA_LEAD', 'qa-lead-1')
    expect(selfRes.options.map((o) => o.target)).not.toContain('CANNOT_REPRODUCE')
    expect(selfRes.blockedReasons.join(' ')).toContain('Separation of duties')

    const otherRes = getPermittedTransitions(pending, 'QA', 'qa-2')
    expect(otherRes.options.map((o) => o.target)).toContain('CANNOT_REPRODUCE')
  })

  it('gives NONE role read-only permissions and blocks internal QA comments for DEVELOPER/NONE', () => {
    expect(canCreateDefect('NONE')).toBe(false)
    expect(canCreateDefect('QA')).toBe(true)
    expect(canSeeInternalQaComments('NONE')).toBe(false)
    expect(canSeeInternalQaComments('DEVELOPER')).toBe(false)
    expect(canSeeInternalQaComments('QA')).toBe(true)
    expect(canSeeInternalQaComments('QA_LEAD')).toBe(true)
    expect(canSeeInternalQaComments('ADMIN')).toBe(true)
  })
})
