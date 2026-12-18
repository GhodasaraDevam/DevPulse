from __future__ import annotations

from dataclasses import dataclass, field
from threading import Lock


@dataclass
class AnalyticsMetrics:
    """Thread/async-safe low-cardinality metrics for analytics event consumption, rebuild, and reconciliation.

    No user IDs, workspace IDs, event IDs, aggregate IDs, or arbitrary exception messages
    are ever used as metric labels.
    """

    _lock: Lock = field(default_factory=Lock, init=False, repr=False)
    events_consumed: dict[str, int] = field(
        default_factory=lambda: {"processed": 0, "duplicate": 0, "ignored": 0}
    )
    events_invalid: dict[str, int] = field(
        default_factory=lambda: {"malformed": 0, "unsupported_version": 0}
    )
    events_retry_total: int = 0
    events_dead_lettered: dict[str, int] = field(
        default_factory=lambda: {
            "invalid": 0,
            "unsupported_version": 0,
            "retries_exhausted": 0,
        }
    )
    processing_duration_count: int = 0
    processing_duration_sum_seconds: float = 0.0
    processing_duration_max_seconds: float = 0.0
    last_event_lag_seconds: float | None = None
    rebuild_runs: dict[str, int] = field(
        default_factory=lambda: {"completed": 0, "failed": 0}
    )
    rebuild_last_duration_seconds: float | None = None
    reconciliation_discrepancies_last_total: int | None = None

    def record_consumed(self, status: str, duration_seconds: float, lag_seconds: float | None = None) -> None:
        key = status if status in self.events_consumed else "ignored"
        with self._lock:
            self.events_consumed[key] += 1
            self.processing_duration_count += 1
            self.processing_duration_sum_seconds += max(0.0, duration_seconds)
            if duration_seconds > self.processing_duration_max_seconds:
                self.processing_duration_max_seconds = duration_seconds
            if lag_seconds is not None:
                self.last_event_lag_seconds = max(0.0, lag_seconds)

    def record_invalid(self, reason: str) -> None:
        key = reason if reason in self.events_invalid else "malformed"
        with self._lock:
            self.events_invalid[key] += 1

    def record_retry(self) -> None:
        with self._lock:
            self.events_retry_total += 1

    def record_dead_letter(self, reason: str) -> None:
        key = reason if reason in self.events_dead_lettered else "retries_exhausted"
        with self._lock:
            self.events_dead_lettered[key] += 1

    def record_rebuild(self, status: str, duration_seconds: float) -> None:
        key = status if status in self.rebuild_runs else "failed"
        with self._lock:
            self.rebuild_runs[key] += 1
            self.rebuild_last_duration_seconds = max(0.0, duration_seconds)

    def record_reconciliation(self, discrepancies: int) -> None:
        with self._lock:
            self.reconciliation_discrepancies_last_total = max(0, discrepancies)

    def snapshot(self) -> dict[str, object]:
        with self._lock:
            avg_duration = (
                self.processing_duration_sum_seconds / self.processing_duration_count
                if self.processing_duration_count > 0
                else 0.0
            )
            return {
                "events_consumed_total": dict(self.events_consumed),
                "events_invalid_total": dict(self.events_invalid),
                "events_retry_total": self.events_retry_total,
                "events_dead_lettered_total": dict(self.events_dead_lettered),
                "processing_duration_seconds": {
                    "count": self.processing_duration_count,
                    "sum": round(self.processing_duration_sum_seconds, 6),
                    "avg": round(avg_duration, 6),
                    "max": round(self.processing_duration_max_seconds, 6),
                },
                "last_event_lag_seconds": (
                    round(self.last_event_lag_seconds, 3)
                    if self.last_event_lag_seconds is not None
                    else None
                ),
                "rebuild_runs_total": dict(self.rebuild_runs),
                "rebuild_last_duration_seconds": (
                    round(self.rebuild_last_duration_seconds, 6)
                    if self.rebuild_last_duration_seconds is not None
                    else None
                ),
                "reconciliation_discrepancies_last_total": self.reconciliation_discrepancies_last_total,
            }

    def to_prometheus_text(self) -> str:
        snap = self.snapshot()
        lines = [
            "# HELP devpulse_analytics_events_consumed_total Total domain events consumed by outcome status.",
            "# TYPE devpulse_analytics_events_consumed_total counter",
        ]
        for k, v in snap["events_consumed_total"].items():  # type: ignore[union-attr]
            lines.append(f'devpulse_analytics_events_consumed_total{{status="{k}"}} {v}')

        lines.extend([
            "# HELP devpulse_analytics_events_invalid_total Total invalid domain events rejected.",
            "# TYPE devpulse_analytics_events_invalid_total counter",
        ])
        for k, v in snap["events_invalid_total"].items():  # type: ignore[union-attr]
            lines.append(f'devpulse_analytics_events_invalid_total{{reason="{k}"}} {v}')

        lines.extend([
            "# HELP devpulse_analytics_events_retry_total Total consumer retry attempts.",
            "# TYPE devpulse_analytics_events_retry_total counter",
            f'devpulse_analytics_events_retry_total {snap["events_retry_total"]}',
            "# HELP devpulse_analytics_events_dead_lettered_total Total events dead-lettered by reason.",
            "# TYPE devpulse_analytics_events_dead_lettered_total counter",
        ])
        for k, v in snap["events_dead_lettered_total"].items():  # type: ignore[union-attr]
            lines.append(f'devpulse_analytics_events_dead_lettered_total{{reason="{k}"}} {v}')

        dur = snap["processing_duration_seconds"]
        lines.extend([
            "# HELP devpulse_analytics_event_processing_duration_seconds Event processing duration summary.",
            "# TYPE devpulse_analytics_event_processing_duration_seconds summary",
            f'devpulse_analytics_event_processing_duration_seconds_count {dur["count"]}',  # type: ignore[index]
            f'devpulse_analytics_event_processing_duration_seconds_sum {dur["sum"]}',  # type: ignore[index]
        ])
        if snap["last_event_lag_seconds"] is not None:
            lines.extend([
                "# HELP devpulse_analytics_last_event_lag_seconds Lag in seconds of the most recently processed event.",
                "# TYPE devpulse_analytics_last_event_lag_seconds gauge",
                f'devpulse_analytics_last_event_lag_seconds {snap["last_event_lag_seconds"]}',
            ])

        lines.extend([
            "# HELP devpulse_analytics_rebuild_runs_total Total analytics rebuild runs by outcome.",
            "# TYPE devpulse_analytics_rebuild_runs_total counter",
        ])
        for k, v in snap["rebuild_runs_total"].items():  # type: ignore[union-attr]
            lines.append(f'devpulse_analytics_rebuild_runs_total{{status="{k}"}} {v}')

        if snap["rebuild_last_duration_seconds"] is not None:
            lines.extend([
                "# HELP devpulse_analytics_rebuild_last_duration_seconds Duration of the last rebuild run in seconds.",
                "# TYPE devpulse_analytics_rebuild_last_duration_seconds gauge",
                f'devpulse_analytics_rebuild_last_duration_seconds {snap["rebuild_last_duration_seconds"]}',
            ])
        if snap["reconciliation_discrepancies_last_total"] is not None:
            lines.extend([
                "# HELP devpulse_analytics_reconciliation_discrepancies_last_total Discrepancies found in the last reconciliation scan.",
                "# TYPE devpulse_analytics_reconciliation_discrepancies_last_total gauge",
                f'devpulse_analytics_reconciliation_discrepancies_last_total {snap["reconciliation_discrepancies_last_total"]}',
            ])
        return "\n".join(lines) + "\n"
