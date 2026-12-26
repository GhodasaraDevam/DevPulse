import { describe, expect, it } from 'vitest'
import { buildDefectListQueryParams } from '../features/defects/api/defect-api'

describe('buildDefectListQueryParams', () => {
  it('serializes multi-value filters, pagination, archive flag, and sort', () => {
    const sp = buildDefectListQueryParams({
      projectIds: ['p1', 'p2'],
      statuses: ['NEW', 'PENDING_QA_REVIEW'],
      severities: ['BLOCKER'],
      priorities: ['CRITICAL', 'HIGH'],
      environments: ['STAGING', 'PROD'],
      assigneeId: 'dev-1',
      qaOwnerId: 'qa-1',
      createdFrom: '2026-12-01T00:00:00Z',
      includeArchived: true,
      search: 'login',
      page: 1,
      size: 50,
      sort: 'severity,ASC',
    })

    expect(sp.getAll('projectIds')).toEqual(['p1', 'p2'])
    expect(sp.getAll('statuses')).toEqual(['NEW', 'PENDING_QA_REVIEW'])
    expect(sp.getAll('severities')).toEqual(['BLOCKER'])
    expect(sp.getAll('priorities')).toEqual(['CRITICAL', 'HIGH'])
    expect(sp.getAll('environments')).toEqual(['STAGING', 'PROD'])
    expect(sp.get('assigneeId')).toBe('dev-1')
    expect(sp.get('qaOwnerId')).toBe('qa-1')
    expect(sp.get('createdFrom')).toBe('2026-12-01T00:00:00Z')
    expect(sp.get('includeArchived')).toBe('true')
    expect(sp.get('search')).toBe('login')
    expect(sp.get('page')).toBe('1')
    expect(sp.get('size')).toBe('50')
    expect(sp.get('sort')).toBe('severity,ASC')
  })

  it('omits empty optional parameters', () => {
    const sp = buildDefectListQueryParams({ search: '   ' })
    expect(sp.toString()).toBe('')
  })
})
