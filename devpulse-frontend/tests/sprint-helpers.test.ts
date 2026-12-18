import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import {
  buildCreateSprintPayload,
  buildUpdateSprintPayload,
  getInitialUpdateSprintFormValues,
  hasSprintUpdateChanges,
  SPRINT_GOAL_MAX_LENGTH,
  SPRINT_NAME_MAX_LENGTH,
  validateSprintForm,
} from '../src/features/sprints/lib/sprint-form-helpers.ts'
import {
  formatSprintErrorMessage,
  getAvailableSprintActions,
  getEditableSprintFields,
  getSprintStatusLabel,
  isActiveSprintConflictError,
} from '../src/features/sprints/lib/sprint-helpers.ts'
import type { SprintResponse } from '../src/types/sprint.ts'

function makeSprint(overrides: Partial<SprintResponse> = {}): SprintResponse {
  return {
    id: 'sprint-1',
    workspaceId: 'ws-1',
    projectId: 'proj-1',
    name: 'Sprint 14',
    goal: 'Deliver sprint foundation',
    startDate: '2026-12-01',
    endDate: '2026-12-14',
    status: 'PLANNED',
    issueCount: 0,
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-01T10:00:00Z',
    ...overrides,
  }
}

describe('sprint form validation and helpers (Phase 16.9B)', () => {
  it('validates sprint name (2-150 trimmed chars) and optional goal (<= 4000 chars)', () => {
    const emptyErr = validateSprintForm({
      name: '   ',
      goal: '',
      startDate: '2026-12-01',
      endDate: '2026-12-14',
    })
    assert.equal(emptyErr.name, 'Sprint name is required')

    const shortErr = validateSprintForm({
      name: ' A ',
      goal: '',
      startDate: '2026-12-01',
      endDate: '2026-12-14',
    })
    assert.equal(shortErr.name, 'Sprint name must be between 2 and 150 characters')

    const longNameErr = validateSprintForm({
      name: 'X'.repeat(SPRINT_NAME_MAX_LENGTH + 1),
      goal: '',
      startDate: '2026-12-01',
      endDate: '2026-12-14',
    })
    assert.equal(longNameErr.name, 'Sprint name must be between 2 and 150 characters')

    const longGoalErr = validateSprintForm({
      name: 'Valid Sprint',
      goal: 'G'.repeat(SPRINT_GOAL_MAX_LENGTH + 1),
      startDate: '2026-12-01',
      endDate: '2026-12-14',
    })
    assert.equal(longGoalErr.goal, 'Goal must not exceed 4000 characters')

    const valid = validateSprintForm({
      name: '  S1  ',
      goal: 'G'.repeat(SPRINT_GOAL_MAX_LENGTH),
      startDate: '2026-12-01',
      endDate: '2026-12-14',
    })
    assert.deepEqual(valid, {})
  })

  it('validates date range and allows equal startDate and endDate', () => {
    const equalDates = validateSprintForm({
      name: 'One Day Sprint',
      goal: '',
      startDate: '2026-12-10',
      endDate: '2026-12-10',
    })
    assert.deepEqual(equalDates, {})

    const reversedDates = validateSprintForm({
      name: 'Reversed Sprint',
      goal: '',
      startDate: '2026-12-14',
      endDate: '2026-12-01',
    })
    assert.equal(reversedDates.endDate, 'End date must be on or after start date')

    const invalidCalendarDate = validateSprintForm({
      name: 'Invalid Calendar',
      goal: '',
      startDate: '2026-02-30',
      endDate: '2026-12-01',
    })
    assert.equal(invalidCalendarDate.startDate, 'Start date must be a valid YYYY-MM-DD date')
  })

  it('builds create payload and omits blank goal', () => {
    assert.deepEqual(
      buildCreateSprintPayload({
        name: '  Sprint 14  ',
        goal: '   ',
        startDate: '2026-12-01',
        endDate: '2026-12-14',
      }),
      {
        name: 'Sprint 14',
        startDate: '2026-12-01',
        endDate: '2026-12-14',
      },
    )

    assert.deepEqual(
      buildCreateSprintPayload({
        name: 'Sprint 14',
        goal: '  Ship UI  ',
        startDate: '2026-12-01',
        endDate: '2026-12-14',
      }),
      {
        name: 'Sprint 14',
        goal: 'Ship UI',
        startDate: '2026-12-01',
        endDate: '2026-12-14',
      },
    )
  })

  it('restricts date changes on COMPLETED sprints while allowing name and goal updates', () => {
    const completedSprint = makeSprint({ status: 'COMPLETED' })
    const initial = getInitialUpdateSprintFormValues(completedSprint)
    assert.equal(hasSprintUpdateChanges(completedSprint, initial), false)

    const payload = buildUpdateSprintPayload(completedSprint, {
      ...initial,
      name: 'Sprint 14 Renamed',
      goal: 'Updated retrospective goal',
      startDate: '2026-12-02',
      endDate: '2026-12-20',
    })

    assert.deepEqual(payload, {
      name: 'Sprint 14 Renamed',
      goal: 'Updated retrospective goal',
    })
    assert.deepEqual(getEditableSprintFields('COMPLETED'), ['name', 'goal'])
    assert.deepEqual(getEditableSprintFields('PLANNED'), ['name', 'goal', 'startDate', 'endDate'])
  })

  it('returns accurate available actions for PLANNED, ACTIVE, and COMPLETED statuses', () => {
    assert.equal(getSprintStatusLabel('PLANNED'), 'Planned')
    assert.equal(getSprintStatusLabel('ACTIVE'), 'Active')
    assert.equal(getSprintStatusLabel('COMPLETED'), 'Completed')

    assert.deepEqual(getAvailableSprintActions('PLANNED'), {
      canStart: true,
      canComplete: false,
      canDelete: true,
      canEditDetails: true,
      canEditDates: true,
      canReopen: false,
    })

    assert.deepEqual(getAvailableSprintActions('PLANNED', { hasOtherActiveSprint: true }), {
      canStart: false,
      canComplete: false,
      canDelete: true,
      canEditDetails: true,
      canEditDates: true,
      canReopen: false,
      startBlockedReason: 'Another sprint is already active in this project.',
    })

    assert.deepEqual(getAvailableSprintActions('ACTIVE'), {
      canStart: false,
      canComplete: true,
      canDelete: false,
      canEditDetails: true,
      canEditDates: true,
      canReopen: false,
    })

    assert.deepEqual(getAvailableSprintActions('COMPLETED'), {
      canStart: false,
      canComplete: false,
      canDelete: false,
      canEditDetails: true,
      canEditDates: false,
      canReopen: false,
    })
  })

  it('identifies and formats one-active-sprint-per-project 409 conflicts', () => {
    const activeConflict = {
      status: 409,
      message: 'Another sprint is already active in this project',
      fieldErrors: {},
    }
    assert.equal(isActiveSprintConflictError(activeConflict), true)
    assert.equal(
      formatSprintErrorMessage(activeConflict),
      'Only one sprint can be active per project. Complete the active sprint before starting another.',
    )

    const otherConflict = {
      status: 409,
      message: 'Issue is already assigned to a sprint',
      fieldErrors: {},
    }
    assert.equal(isActiveSprintConflictError(otherConflict), false)
    assert.equal(formatSprintErrorMessage(otherConflict), 'Issue is already assigned to a sprint')
  })
})
