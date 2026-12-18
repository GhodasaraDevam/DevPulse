export interface WorkspaceEventEnvelope {
  eventId: string
  eventType: string
  eventVersion: number
  aggregateType: string
  aggregateId: string
  workspaceId: string
  occurredAt: string
  payload: Record<string, unknown>
}

const SUPPORTED_EVENT_VERSIONS = new Set([1])

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

const ISO_TIMESTAMP_REGEX =
  /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$/

export function isValidUuid(value: unknown): value is string {
  return typeof value === 'string' && UUID_REGEX.test(value.trim())
}

export function isValidIsoTimestamp(value: unknown): value is string {
  if (typeof value !== 'string') {
    return false
  }
  const trimmed = value.trim()
  if (!ISO_TIMESTAMP_REGEX.test(trimmed)) {
    return false
  }
  return !Number.isNaN(Date.parse(trimmed))
}

export function extractUuidField(
  payload: Record<string, unknown>,
  key: string,
): string | null {
  const value = payload[key]
  return isValidUuid(value) ? value.trim() : null
}

export function parseWorkspaceEventMessage(
  rawBody: string,
  expectedWorkspaceId: string,
): WorkspaceEventEnvelope | null {
  if (!rawBody || !isValidUuid(expectedWorkspaceId)) {
    return null
  }

  let parsed: unknown
  try {
    parsed = JSON.parse(rawBody)
  } catch {
    return null
  }

  if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
    return null
  }

  const candidate = parsed as Record<string, unknown>
  const {
    eventId,
    eventType,
    eventVersion,
    aggregateType,
    aggregateId,
    workspaceId,
    occurredAt,
    payload,
  } = candidate

  if (typeof eventId !== 'string' || eventId.trim().length === 0) {
    return null
  }

  if (typeof eventType !== 'string' || eventType.trim().length === 0) {
    return null
  }

  if (
    typeof eventVersion !== 'number' ||
    !Number.isInteger(eventVersion) ||
    !SUPPORTED_EVENT_VERSIONS.has(eventVersion)
  ) {
    return null
  }

  if (typeof aggregateType !== 'string' || aggregateType.trim().length === 0) {
    return null
  }

  if (!isValidUuid(aggregateId)) {
    return null
  }

  if (!isValidUuid(workspaceId) || workspaceId.trim() !== expectedWorkspaceId.trim()) {
    return null
  }

  if (!isValidIsoTimestamp(occurredAt)) {
    return null
  }

  if (typeof payload !== 'object' || payload === null || Array.isArray(payload)) {
    return null
  }

  return {
    eventId: eventId.trim(),
    eventType: eventType.trim(),
    eventVersion,
    aggregateType: aggregateType.trim(),
    aggregateId: aggregateId.trim(),
    workspaceId: workspaceId.trim(),
    occurredAt: occurredAt.trim(),
    payload: payload as Record<string, unknown>,
  }
}
