# DevPulse — Release Evidence & Recording Index

This directory indexes verification recordings for the **Enterprise QA Defect Management** production release (`eb821f6`, [PR #1](https://github.com/GhodasaraDevam/DevPulse/pull/1), [CI Run #17 Attempt #2](https://github.com/GhodasaraDevam/DevPulse/actions/runs/51944463219)).

See the full release documentation in [RELEASE_EVIDENCE.md](../RELEASE_EVIDENCE.md).

## Recording Inventory

| Evidence Filename | What It Demonstrates | Verification Date | Availability |
| --- | --- | --- | --- |
| `recording_7.mp4` | Production migration preflight verification confirming Flyway `public` schema at `V23` and Alembic `analytics` schema readiness prior to executing `0004_qa_defect_projections`. | 2026-12-26 | **PENDING** |
| `recording_8.mp4` | Production defect creation through the live UI creating temporary defect `DPQA-DEF-1` and confirming initial state and registration. | 2026-12-26 | **PENDING** |
| `recording_9.mp4` | Production E2E verification demonstrating the `NEW → DEFERRED` transition, event delivery (`DEFECT_CREATED`, `DEFECT_STATUS_CHANGED`), analytics projection updates, Bug Register and QA Dashboard rendering, zero duplicate events, zero failed requests, and zero console errors. | 2026-12-26 | **PENDING** |
| `recording_10.mp4` | Production archival verification demonstrating UI-driven archival of `DPQA-DEF-1`, `is_archived=true`, single `DEFECT_ARCHIVED` event delivery, preservation of three immutable audit activities, and zero active defects in the Bug Register and QA Dashboard. | 2026-12-26 | **PENDING** |

## Status Notes

- None of the four recording files (`recording_7.mp4`, `recording_8.mp4`, `recording_9.mp4`, `recording_10.mp4`) were found in the repository workspace or accessible local directories at the time this index was generated.
- To avoid fabricating paths or broken links, all four entries are marked **PENDING** and intentionally omit file links until the verified `.mp4` files are placed in `docs/evidence/`.
- When attaching recordings, confirm they contain no credentials, tokens, private identifiers, or database hostnames before committing.
