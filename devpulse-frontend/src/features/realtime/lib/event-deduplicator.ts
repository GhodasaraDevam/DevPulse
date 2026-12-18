const DEFAULT_MAX_DEDUP_IDS = 500

/**
 * Bounded FIFO deduplicator keyed by `eventId` to protect against at-least-once
 * duplicate WebSocket event delivery.
 */
export class EventDeduplicator {
  private readonly maxSize: number
  private readonly seenIds = new Set<string>()

  constructor(maxSize = DEFAULT_MAX_DEDUP_IDS) {
    this.maxSize = Math.max(1, maxSize)
  }

  /**
   * Returns `true` if `eventId` has not been seen yet (and records it),
   * or `false` if it is a duplicate or empty.
   */
  shouldProcess(eventId: string): boolean {
    const normalized = eventId.trim()
    if (!normalized) {
      return false
    }

    if (this.seenIds.has(normalized)) {
      return false
    }

    if (this.seenIds.size >= this.maxSize) {
      const oldest = this.seenIds.values().next().value
      if (oldest !== undefined) {
        this.seenIds.delete(oldest)
      }
    }

    this.seenIds.add(normalized)
    return true
  }

  clear(): void {
    this.seenIds.clear()
  }

  size(): number {
    return this.seenIds.size
  }
}
