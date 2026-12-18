import type { CreateSprintRequest, SprintResponse, UpdateSprintRequest } from '@/types/sprint'

export const SPRINT_NAME_MIN_LENGTH = 2
export const SPRINT_NAME_MAX_LENGTH = 150
export const SPRINT_GOAL_MAX_LENGTH = 4000

const ISO_DATE_REGEX = /^\d{4}-\d{2}-\d{2}$/

export interface SprintFormValues {
  name: string
  goal: string
  startDate: string
  endDate: string
}

export interface SprintFieldErrors {
  name?: string
  goal?: string
  startDate?: string
  endDate?: string
}

function isValidIsoCalendarDate(value: string): boolean {
  if (!ISO_DATE_REGEX.test(value)) return false
  const [yearStr, monthStr, dayStr] = value.split('-')
  const year = Number(yearStr)
  const month = Number(monthStr)
  const day = Number(dayStr)
  const date = new Date(Date.UTC(year, month - 1, day))
  return (
    date.getUTCFullYear() === year &&
    date.getUTCMonth() === month - 1 &&
    date.getUTCDate() === day
  )
}

export function validateSprintForm(
  values: SprintFormValues,
  options: { validateDates?: boolean } = {},
): SprintFieldErrors {
  const validateDates = options.validateDates ?? true
  const errors: SprintFieldErrors = {}

  const trimmedName = values.name.trim()
  if (!trimmedName) {
    errors.name = 'Sprint name is required'
  } else if (
    trimmedName.length < SPRINT_NAME_MIN_LENGTH ||
    trimmedName.length > SPRINT_NAME_MAX_LENGTH
  ) {
    errors.name = 'Sprint name must be between 2 and 150 characters'
  }

  if (values.goal.length > SPRINT_GOAL_MAX_LENGTH) {
    errors.goal = 'Goal must not exceed 4000 characters'
  }

  if (validateDates) {
    const start = values.startDate.trim()
    const end = values.endDate.trim()
    const startValid = isValidIsoCalendarDate(start)
    const endValid = isValidIsoCalendarDate(end)

    if (!start) {
      errors.startDate = 'Start date is required'
    } else if (!startValid) {
      errors.startDate = 'Start date must be a valid YYYY-MM-DD date'
    }

    if (!end) {
      errors.endDate = 'End date is required'
    } else if (!endValid) {
      errors.endDate = 'End date must be a valid YYYY-MM-DD date'
    }

    if (startValid && endValid && end < start) {
      errors.endDate = 'End date must be on or after start date'
    }
  }

  return errors
}

export function buildCreateSprintPayload(values: SprintFormValues): CreateSprintRequest {
  const trimmedGoal = values.goal.trim()
  return {
    name: values.name.trim(),
    ...(trimmedGoal ? { goal: trimmedGoal } : {}),
    startDate: values.startDate.trim(),
    endDate: values.endDate.trim(),
  }
}

export function getInitialUpdateSprintFormValues(sprint: SprintResponse): SprintFormValues {
  return {
    name: sprint.name,
    goal: sprint.goal ?? '',
    startDate: sprint.startDate,
    endDate: sprint.endDate,
  }
}

export function buildUpdateSprintPayload(
  sprint: SprintResponse,
  values: SprintFormValues,
): UpdateSprintRequest {
  const payload: UpdateSprintRequest = {}

  const trimmedName = values.name.trim()
  if (trimmedName !== sprint.name) {
    payload.name = trimmedName
  }

  const trimmedGoal = values.goal.trim()
  const existingGoal = sprint.goal ?? ''
  if (trimmedGoal !== existingGoal) {
    payload.goal = trimmedGoal
  }

  if (sprint.status !== 'COMPLETED') {
    const nextStart = values.startDate.trim()
    const nextEnd = values.endDate.trim()
    if (nextStart && nextStart !== sprint.startDate) {
      payload.startDate = nextStart
    }
    if (nextEnd && nextEnd !== sprint.endDate) {
      payload.endDate = nextEnd
    }
  }

  return payload
}

export function hasSprintUpdateChanges(
  sprint: SprintResponse,
  values: SprintFormValues,
): boolean {
  return Object.keys(buildUpdateSprintPayload(sprint, values)).length > 0
}
