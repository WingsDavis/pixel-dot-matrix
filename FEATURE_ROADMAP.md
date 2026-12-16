# Pixel Dot Matrix Feature Roadmap

Last updated: 2026-12-12

This roadmap tracks the 20 planned product improvements across the mobile app,
Wear app, Watch Face Format bundle, synchronization layer, and local data model.

## Status Legend

- `[ ]` Not started
- `[-]` Partial foundation exists
- `[~]` In progress
- `[x]` Complete and verified
- `[!]` Blocked by a documented dependency or platform limitation

An item is complete only when its acceptance criteria pass on the Pixel phone and
Pixel Watch, relevant automated tests pass, and `IMPLEMENTATION.md` is updated.

## Progress Summary

| Phase | Items | Complete | In progress | Partial | Not started |
|---|---:|---:|---:|---:|---:|
| 1. State and reliability | 1-5 | 5 | 0 | 0 | 0 |
| 2. Phone productivity | 6-10 | 2 | 3 | 0 | 0 |
| 3. Wear experience | 11-14 | 0 | 4 | 0 | 0 |
| 4. Watch Face Studio | 15-17 | 0 | 3 | 0 | 0 |
| 5. Protection and privacy | 18-20 | 0 | 3 | 0 | 0 |
| **Total** | **20** | **7** | **13** | **0** | **0** |

## Master Tracker

| ID | Feature | Priority | Status | Depends on |
|---:|---|---|---|---|
| 1 | Persist timer settings | P0 | `[x]` | None |
| 2 | Shared timer authority | P0 | `[x]` | 1 |
| 3 | Reliable offline synchronization | P0 | `[x]` | 2 |
| 4 | Watch-face configuration persistence | P0 | `[x]` | 1, 3 |
| 5 | Session automation | P1 | `[x]` | 1, 2 |
| 6 | Compact task queue | P1 | `[x]` | 1 |
| 7 | Daily focus target | P1 | `[~]` | 1, 2 |
| 8 | Useful insights | P1 | `[~]` | 7 |
| 9 | Backup and export | P2 | `[~]` | 1, 8 |
| 10 | Android Quick Settings tile | P1 | `[x]` | 2 |
| 11 | Actionable complications | P1 | `[~]` | 2, 3, 7 |
| 12 | Watch-side quick actions | P1 | `[~]` | 2, 3 |
| 13 | Better haptic language | P1 | `[~]` | 1, 5 |
| 14 | Ambient safeguards | P0 | `[~]` | 4 |
| 15 | Watch-face theme presets | P1 | `[~]` | 4 |
| 16 | Logo controls | P2 | `[~]` | 4 |
| 17 | Custom color support | P2 | `[~]` | 4, WFF constraints |
| 18 | Domain management | P1 | `[~]` | 1 |
| 19 | Unified incident capture | P1 | `[~]` | 2, 3 |
| 20 | Privacy dashboard | P1 | `[~]` | 1, 9, 18 |

## Phase 1: State and Reliability

### 1. Persist Timer Settings `[x]`

**Scope**
- Add mobile DataStore preferences for focus duration, short break duration,
  long break duration, long-break cadence, and automation settings.
- Hydrate `PomodoroEngine` before rendering the timer.
- Persist changes without resetting unrelated preferences.
- Add a schema version and migration path from current in-memory defaults.

**Acceptance criteria**
- [x] All durations survive process death, reboot, and application updates.
- [x] Invalid or old values migrate to safe bounded defaults.
- [x] Unit tests cover defaults, writes, reads, and migration.
- [x] Settings UI reflects persisted values on first composition.

### 2. Shared Timer Authority `[x]`

**Existing foundation**
- Phone and Wear already exchange timer state and control messages.
- Both devices can currently issue commands.

**Scope**
- Introduce `TimerSnapshot`: revision, source node, state, remaining time,
  running flag, session ID, updated-at timestamp, and monotonic anchor.
- Make the phone authoritative while connected; allow a leased Wear authority
  when standalone.
- Resolve stale and simultaneous commands deterministically.
- Calculate elapsed time from anchors instead of relying on message frequency.

**Acceptance criteria**
- [x] Phone and watch differ by no more than one second after reconciliation.
- [x] Stale revisions cannot overwrite newer state.
- [x] Start, pause, skip, reset, and phase selection work from either device.
- [x] Reconnecting after standalone use produces one deterministic state.
- [x] Tests cover conflict, stale message, reconnect, and clock drift cases.

### 3. Reliable Offline Synchronization `[x]`

**Existing foundation**
- Persistent DataItems, urgent writes, revisions, and watch acknowledgements exist
  for watch-face configuration.

**Scope**
- Add an outbox for timer commands, configuration, incidents, and tasks.
- Track `Pending`, `Delivered`, `Applied`, `Failed`, and retry count.
- Coalesce superseded timer/configuration updates.
- Retry on node connection, app resume, and bounded backoff.

**Acceptance criteria**
- [x] Changes made offline apply after reconnection without user repetition.
- [x] Duplicate delivery is idempotent.
- [x] UI distinguishes local save from watch application.
- [x] Failed operations expose a retry action and useful error reason.
- [x] Integration tests cover disconnect, reconnect, and duplicate delivery.

### 4. Watch-Face Configuration Persistence `[x]`

**Existing foundation**
- The Wear app stores configuration in SharedPreferences.
- Colors, custom text, logo, and acknowledgement paths exist.

**Scope**
- Persist the phone editor model in DataStore.
- Load the last applied configuration when Watch Face Studio opens.
- Add `Reset to Default` for colors, text, logo, and visibility.
- Record last local revision and last watch-applied revision separately.

**Acceptance criteria**
- [x] Editor state survives process death and reboot.
- [x] Reset removes the custom logo and restores `ws_logo`.
- [x] The phone shows when local and watch configurations differ.
- [x] Reinstalling/updating WFF does not silently erase the phone preset.

### 5. Session Automation `[x]`

**Scope**
- Add automatic break start and automatic focus restart toggles.
- Make long-break cadence configurable from 2-8 completed focus sessions.
- Separate manual Next cycling from automatic session cadence.
- Add per-transition sound, notification, and haptic preferences.

**Acceptance criteria**
- [x] Manual Next always cycles Focus -> Short -> Long -> Focus.
- [x] Automatic completion follows configured cadence.
- [x] Automation works with the app backgrounded and after process recreation.
- [x] Phone and watch transition once, without duplicate notifications.

## Phase 2: Phone Productivity

### 6. Compact Task Queue `[x]`

**Scope**
- Add a Room task entity with title, order, status, estimate, and timestamps.
- Build compact add, reorder, complete, skip, and select interactions.
- Associate each session record with a stable task ID.
- Sync only current/next task summaries to Wear.

**Acceptance criteria**
- [x] Users can prepare and reorder tasks quickly.
- [x] Completing a focus session can advance to the next task.
- [x] Deleted tasks do not invalidate historical session records.
- [x] Long titles truncate safely on the watch.

### 7. Daily Focus Target `[~]`

**Scope**
- Support target type: focused minutes or completed sessions.
- Store target, timezone, and reset boundary.
- Add a compact home metric and progress complication data.

**Acceptance criteria**
- [x] Daily progress is correct across midnight and timezone changes.
- [x] Editing a target does not rewrite historical sessions.
- [ ] Phone and watch show the same target progress.
- [x] Users can disable the target entirely.

**Verification**
- DataStore persistence, active-time recording, calendar/DST boundaries, both
  target modes, disabled/expired Wear snapshots, and phone control interaction
  are covered by automated tests.
- Process recreation retains active focus, replays pending pauses/completions
  once, and preserves old history through the additive Room 7 -> 8 migration.
- The phone UI has a rendered 360dp large-text check. All three APK modules build.
- On 2026-10-21, a QA-only fixture on Pixel 9 (API 37) published a session target
  of 3 with one completed focus. Pixel Watch 3 (API 37) stored the same enabled
  target, completed count, focus time, timezone, and reset boundary.
- Visible watch target and watch-face complication refresh still need a
  connected-device check. Keep this item in progress until that passes.
- Wear displays the latest phone-authored goal snapshot while disconnected and
  expires that snapshot at its daily reset boundary.

### 8. Useful Insights `[~]`

**Existing foundation**
- Session and panic history, resilience scoring, and incident records exist.

**Scope**
- Add daily/weekly focus minutes, completion rate, uninterrupted-session average,
  distraction categories, and panic recovery time.
- Define metrics centrally instead of calculating them directly in composables.
- Add date range and task/category filters.
- Redesign with compact retro metrics and dense history rows.

**Acceptance criteria**
- [x] Every metric has one documented formula in `docs/INSIGHTS.md`.
- [x] Empty, partial, and large datasets render correctly.
- [x] Metric tests use fixed timestamps and expected results.
- [x] Screen remains responsive with at least 10,000 local records.

**Implementation notes**
- Date presets/custom dates, recorded-task filters, and incident-category filters
  are implemented without a destructive history migration.
- Focus totals count saved interrupted work and clip at calendar boundaries;
  completion explicitly measures ended focus intervals. Recovery is panic-only.
- Calculations run off the main thread. Daily/weekly summaries and every matching
  history record are available, with lazy searchable filters and history rows.
- Fixed-time logic, isolated picker search/selection, and 10,000-record
  aggregation/lazy-navigation tests pass. Render checks cover 360dp at 1.3x/2x
  text and landscape. The device dialog integration test compiles in CI.
- Pixel 9 API 37 passed the native date/task/category picker integration,
  weekly/reset controls, empty and incident-only states, and 10,000-record
  navigation/search on 2026-10-21. Last-row navigation took 120 ms. The fixture
  tests do not modify the normal app's history.
- TalkBack remains unverified. The host renderer's native-dialog idling problem
  does not reproduce in the physical-phone picker test. Keep the overall item
  in progress until the accessibility check is complete.

### 9. Backup and Export `[~]`

**Scope**
- Export sessions, incidents, tasks, and settings as versioned JSON.
- Export analysis-friendly session and incident CSV files.
- Add Android Storage Access Framework import/export.
- Validate imports before changing the database; use a transaction.

**Acceptance criteria**
- [x] Exported CSV opens correctly with stable UTF-8 headers.
- [x] JSON round-trip restores supported local data.
- [x] Invalid or newer schemas fail without partial import.
- [ ] Users can separately delete history, preferences, and media.

**Implementation and verification**
- Versioned JSON, UTF-8 CSV, system file pickers, pre-import validation, and a
  confirmation preview are implemented. See `docs/BACKUP.md` for the contract.
- Record merge and a durable pending-settings journal commit together. Settings
  replay after interruption without importing live authority or command queues.
- Granular deletion reports completion/failure after local writes; remote logo
  reset is explicitly queued rather than falsely confirmed.
- Host tests cover round trips, hostile input, CSV escaping/formula protection,
  duplicate delivery, rollback, settings replay, and backup exclusions.
- Native file-provider, disk-full/process-kill, and connected-watch application
  remain device checks. Keep the feature in progress until those pass.

### 10. Android Quick Settings Tile `[x]`

**Scope**
- Add a `TileService` with start/pause as the primary action.
- Use secondary launch action for phase and panic controls.
- Reflect current timer phase and running state.

**Acceptance criteria**
- [x] Tile state updates after phone or watch commands.
- [x] Action works when the application UI is closed.
- [x] Locked-device behavior is explicit and secure.
- [x] Tile does not create duplicate timer engines.

**Implementation and verification**
- One application-scoped runtime backs the tile, phone UI, foreground host, and
  background Wear listener. Sensor and panic haptics remain UI-owned.
- Host tests cover cold hydration, persisted command deduplication, foreground
  denial, post-memory failed commits, canceled reconciliation/restoration,
  queued settings, automation/task accounting, and bounded tile refreshes.
- The full gate passed 133 phone and 3 Wear tests plus all three APK builds.
- Pixel 9 API 37 passed both QA lifecycle tests on 2026-10-21: closing the UI
  retains the timer, duplicate pause is harmless, and a real 60-second focus
  completes once into a running break with one saved interval and notification.
- The real system tile recreated the phone process and started the timer. A
  Pixel Watch 3 API 37 pause changed its label to `Focus start` and persisted the
  command. The secondary action resolves to the phone controls.
- The user's lock/cancel/normal-unlock retest passed after removing deferred
  toggles. The timer remained paused with identical seconds, revision, and
  timestamp. Fresh unlocked tile Start/Pause then worked. Locked taps open
  controls without scheduling a timer mutation.
- Notification denial, long-duration Doze/OEM battery restrictions, and Play
  `specialUse` approval are not established by the physical checks. See
  `docs/QUICK_SETTINGS.md`.

## Phase 3: Wear Experience

### 11. Actionable Complications `[~]`

**Existing foundation**
- Progress, custom text, bottom-right status, and logo providers exist.

**Scope**
- Add daily target and next-break provider modes.
- Add tap actions that open the correct Wear screen or perform safe controls.
- Keep third-party provider selection owned by the Pixel Watch editor.

**Acceptance criteria**
- [x] Providers return valid preview and runtime data for every declared type.
- [ ] Taps work from interactive mode without duplicate commands.
- [x] Missing phone connectivity produces useful standalone data.
- [x] Provider updates are requested after every relevant state change.

**Implementation and verification**
- Runtime and preview data validate the advertised types. App-owned taps only
  navigate to the active timer, daily target, or panic controls. The legacy logo
  link now opens panic controls rather than sending a second command.
- Time-dependent text keeps date/countdown content current without polling.
  Modern ranged progress uses a bounded platform-clock expression; older Wear
  versions retain a bounded static fallback. Missing or stale measurements are
  not replaced with invented heart rate, streak, or battery values.
- Shared refresh routing covers progress, custom text, bottom-right, target, and
  logo providers, coalesces identical callbacks, and avoids per-second pushes.
  Fallback provider refresh is 300 seconds; logo changes are push-driven.
- The phone gate passed 133 tests, compiled instrumentation, and built phone and
  WFF APKs. All 39 Wear tests and the Wear APK build pass, including native image
  decoding, stale/duplicate snapshots, restored phase persistence, expiry,
  canceled navigation, and same-BPM sample freshness.
- The watch is not connected, so physical interactive taps, provider binding,
  and actual watch rendering remain pending. The user requested code and
  automated testing for now. Do not mark the overall item complete from host
  tests alone; see [Complication Verification](docs/COMPLICATIONS.md).

### 12. Watch-Side Quick Actions `[~]`

**Existing foundation**
- Wear supports start, pause, skip, phase commands, and panic interactions.

**Scope**
- Consolidate actions into one compact Wear control surface.
- Add `Mark distraction` with deferred phone detail entry.
- Disable or explain actions that cannot be completed offline.

**Acceptance criteria**
- [ ] Every action provides immediate visual and haptic acknowledgement.
- [x] Offline actions reconcile through the outbox.
- [x] No action triggers twice from repeated Data Layer delivery.
- [x] Controls fit small and large round Wear displays.

**Implementation and verification**
- The watch journals commands atomically, publishes persistent DataItems, and
  retains queued/sent/applied/failed receipt states with explicit retry. Legacy
  queued IDs migrate without silently dropping the original preference data.
- A protected persisted retry job removes Activity-only replay dependence.
  The phone runtime applies both durable and message routes through the same
  authority and returns an applied acknowledgement only after persistence.
- Quick actions scroll with the crown and expose receipt/failure feedback.
  Standalone timers keep their existing lease/snapshot reconciliation rather
  than replaying a new Start on reconnection.
- The gates pass 138 phone and 91 Wear tests and build all three APKs. Rendered
  192dp/228dp round layouts and 1.3x text were inspected; actions and retry remain
  reachable without clipped labels. Tests cover job cancellation, legacy-first
  capture time, and receipt selection across recreation.
- Radio reconnect, physical haptic feedback, and system background-policy
  checks remain pending; see [Watch Quick Actions](docs/WATCH_QUICK_ACTIONS.md).

### 13. Better Haptic Language `[~]`

**Existing foundation**
- Focus, panic, and frustration flows already use vibration.

**Scope**
- Define named patterns for focus complete, short break, long break, warning,
  panic, success, and command failure.
- Add watch-side intensity and enable/disable preferences.
- Centralize haptic dispatch and debounce.

**Acceptance criteria**
- [ ] Patterns are perceptibly distinct on the Pixel Watch.
- [x] Preferences persist and apply without restart.
- [ ] Ambient/background restrictions are handled without crashes.
- [x] Duplicate messages cannot replay alerts within the debounce window.

**Implementation and verification**
- Named cues now distinguish completed focus, short/long break, recovery,
  warning, panic, success, and failure. The dispatcher shares live preferences,
  intensity ceilings, capability-aware tick fallback, and cross-instance
  debounce. Repeated high-frequency cues do not write preferences per tick.
- Recovery and component press feedback use the dispatcher instead of bypassing
  user settings. Panic pulses stop during recovery and all ongoing feedback
  stops when the Activity leaves the foreground.
- Alert messages enter through the background service only; successful alert
  launches are remembered across service recreation. Named phase/warning and
  command-result events carry stable identifiers.
- The Wear suite covers 123 automated checks, including live settings controls,
  capability fallbacks, disabled/background suppression, silent launch failure,
  loop replacement, and one-shot cue preservation. Timer restart tests cover
  fresh warning identifiers without changing pause/resume identifiers.
- Physical pattern distinction, ambient restrictions, and calibration remain
  pending because the watch is unavailable; see [Haptics](docs/HAPTICS.md).

### 14. Ambient Safeguards `[~]`

**Scope**
- Audit burn-in movement, pixel ratio, and static bright regions.
- Hide seconds and nonessential imagery in ambient mode.
- Reduce complication update frequency and redraw work.
- Add battery-aware behavior where supported without misleading time display.

**Acceptance criteria**
- [ ] WFF validates and remains nonblank in interactive and ambient modes.
- [ ] No important content clips on supported round dimensions.
- [ ] Twenty-four-hour ambient soak test shows no renderer failures.
- [ ] Battery usage is compared before and after the change.

**Implementation and verification**
- Ambient now has one independent dim hour/minute clock; all interactive
  imagery, complications, arcs, and countdowns are hidden.
- Official WFF v2 schema and memory checks pass. The schema audit also repaired
  pre-existing invalid elements and missing complication bounds.
- Geometry checks enforce a conservative 14.15% lit-area upper bound and safe
  round bounds with system shift. CI/release gates validate schema and memory.
- Actual rendering, binding, clipping, 24-hour soak, and battery comparison
  remain pending; see [Ambient safeguards](docs/AMBIENT.md).

## Phase 4: Watch Face Studio

### 15. Watch-Face Theme Presets `[~]`

**Existing foundation**
- WFF flavors and independent hour/minute/second color configurations exist.

**Scope**
- Add phone presets: Original, Terminal, High Contrast, Focus, and user presets.
- Save name, colors, text, logo visibility, and app-owned complication content.
- Support duplicate, rename, apply, and delete for user presets.

**Acceptance criteria**
- [x] Built-in presets cannot be accidentally deleted.
- [x] Applying a preset produces one versioned configuration transaction.
- [x] Editor preview exactly reflects the stored preset fields.
- [x] WFF-owned and app-owned settings are clearly distinguished.

**Implementation and verification**
- User presets support save, duplicate, rename, delete, and recreation; built-ins
  are protected. Presets store the palette, text, logo visibility, and owned
  content modes, not provider bindings or a separate logo image.
- One writer orders preset apply, drafts, replay, reset, and live backup restore.
  Optimistic editor state cannot be overwritten by an older draft/store echo;
  stale acknowledgements cannot mark new edits applied. Sends have a deadline.
- Twenty-four transaction regressions cover ordering, clock rollback, failures,
  timeouts, cancellation, and restore. Native phone-preview checks cover colors,
  phases, owned slots, targets, logos, and ambient pixel invariance.
- The Wear receiver validates schema/order/input and rolls back failed writes.
  The WFF defaults new bottom slots to the owned status provider with day/date
  fallback; existing provider choices are not replaced.
- All code acceptance checks are covered; actual editor/provider binding and
  watch output remain pending. See [Presets](docs/PRESETS.md).
- Final gate: 172 phone and 131 Wear tests passed; all APKs, phone
  instrumentation compilation, and official WFF schema/memory validation pass.

### 16. Logo Controls `[~]`

**Existing foundation**
- Phone image picker, PNG resizing, Data Layer asset transfer, Wear storage,
  fallback `ws_logo`, and SMALL_IMAGE provider exist.

**Scope**
- Add crop, pan, zoom, fit/fill, transparent background preview, and reset.
- Store original and rendered metadata without retaining unnecessary media.
- Validate dimensions, decoded memory use, and transfer size.

**Acceptance criteria**
- [x] Portrait, landscape, square, transparent, and large images render safely.
- [ ] Reset deletes custom media and immediately restores `ws_logo`.
- [x] Preview and watch use the same crop transform.
- [x] Corrupt or unsupported images fail with a useful message.

**Implementation and verification**
- A bounded normalized source and atomic manifest preserve fit/fill, zoom,
  pan, and transparent padding. Preview/export use one 128px rendered PNG.
- Local image edits run in invocation order. Reset intent is durable before
  deletion, interrupted cleanup recovers on restart, and newer selections cannot
  be erased by older cleanup retries.
- Watch storage validates PNG/schema/order/checksum before an applied receipt.
  Hidden logos use transparent image data with no tap action; the independent
  invisible launch overlay is removed. The default preview uses the real asset.
- Native image tests cover geometry, alpha, EXIF, decode/memory bounds, corrupt
  input, recreation, write failure, queue ordering, and reset recovery. Android
  9+ uses strict partial-image rejection; older decoding compatibility is noted
  in [Logos](docs/LOGOS.md).
- Actual phone-to-watch crop appearance, provider binding, hidden-logo taps,
  and offline reset/reinstall checks remain pending. The reset checkbox stays
  open until that physical verification; no watch result is inferred from ACKs.
- Final automated gate: 229 phone and 157 Wear tests pass, all three APKs and
  phone instrumentation sources build, and official WFF v2 schema/memory checks
  pass. No physical-device installation or testing was performed in this pass.

**Continuation**
- The user authorized local completion of items 17-20 on 2026-12-11, in order.
  Do not publish or deploy this continuation. Earlier device-only checks remain open.

### 17. Custom Color Support `[~]`

**Existing foundation**
- Twenty declared WFF color presets exist for hour, minute, and second.

**Scope**
- Add hex/RGB entry, recent colors, and contrast warnings on the phone.
- Determine whether arbitrary colors can be represented by the deployed WFF
  schema. If not, keep WFF presets authoritative and label custom colors as
  preview-only until rendering architecture changes.

**Acceptance criteria**
- [x] Valid hex/RGB input is normalized consistently.
- [x] Low-contrast colors receive a warning without blocking deliberate use.
- [x] The UI never claims a custom WFF color was applied when it was not.
- [x] Architecture decision is documented before implementation is marked done.

**Implementation and verification**
- Hex/RGB validation, alpha-aware sRGB contrast, normalized recent colors and
  ordered recreation/restore pass focused phone regressions. Hour/minute/second
  custom overrides are explicitly preview-only; native colors remain editor-owned.
- Session rendering uses provider phase tags, not duration thresholds; old provider
  text remains compatible. Unknown/absent/idle providers leave the clock visible.
- See [Colors](docs/COLORS.md) for the architecture decision. Physical native-editor
  previews and runtime session-color rendering remain pending; keep `[~]`.

## Phase 5: Protection and Privacy

### 18. Domain Management `[~]`

**Existing foundation**
- The local DNS VPN parses queries and blocks a hardcoded domain set.

**Scope**
- Store user-editable domain rules and named blocking profiles.
- Normalize IDN, subdomain, casing, trailing-dot, and duplicate input.
- Add temporary unblock with an explicit countdown and audit event.
- Apply a selected profile automatically during focus sessions if enabled.

**Acceptance criteria**
- [ ] Valid domains block without breaking unrelated DNS traffic.
- [x] Invalid rules cannot enter the active matcher.
- [x] Temporary unblock automatically expires after process recreation.
- [x] Tests cover DNS parsing, normalization, matching, and forwarding.

**Implementation and verification**
- Named profiles, strict IDN/label validation, atomic profile selection/deletion,
  expiry persistence and manual session overrides are implemented.
- Automatic activation belongs to the application timer runtime, not the phone
  ViewModel. Focus-running, paused/idle, preference changes, manual off and runtime
  recreation are covered by focused regression tests.
- Service-owned VPN state distinguishes starting, active, failed, revoked and off.
  See [Domains](docs/DOMAINS.md) for DNS-only coverage and upstream disclosure.
- 10 packet tests and 7 loopback UDP tests pass, including checksums, malformed
  packets, response matching, large replies, timeout, cancellation and socket
  protection failure. No public resolver or physical VPN was used for these tests.
- Actual consent/revocation, device routing, background-start restrictions and
  radio transitions remain physical checks; keep `[~]`.

### 19. Unified Incident Capture `[~]`

**Existing foundation**
- Phone incident auditing, panic records, and Wear panic messaging exist.

**Scope**
- Create a single versioned incident entity and stable incident ID.
- Let Wear capture a minimal event; complete details later on the phone.
- Merge panic, distraction, and frustration sources without duplicate records.

**Acceptance criteria**
- [ ] One event produces one incident across both devices.
- [ ] Offline Wear incidents sync and remain editable on the phone.
- [x] Dismissal and completion states reconcile deterministically.
- [x] Existing panic logs migrate without data loss.

**Implementation and verification**
- Phone transactions save canonical status and queue delivery together. The watch
  journals captures/outcomes and persists received statuses before acknowledging.
  Terminal outcomes survive late triggers, recoveries and note edits. New panic
  alerts identify the event rather than guessing from the current screen.
- Host tests pass for the actual 4 -> 5 -> 6 migrations, offline capture times,
  duplicate transports, recovery-before-trigger, independent incident IDs,
  editable saved fields, pending-audit order and watch status recreation.
- [Incidents](docs/INCIDENTS.md) documents mixed-version limitations. Real paired
  reconnect and watch delivery, alert suppression and native dialog behavior
  remain pending. The editable form was tested outside the platform dialog.

### 20. Privacy Dashboard `[~]`

**Existing foundation**
- The app is local-first and has permission and local-data controls.

**Scope**
- Show sensor, overlay, VPN, activity, notification, and Wear connectivity state.
- Explain data categories and storage locations in concise language.
- Add granular deletion for sessions, incidents, tasks, settings, and logo media.
- Add open-source license and source repository entries.

**Acceptance criteria**
- [ ] Permission state refreshes after returning from system settings.
- [ ] Every displayed data category has a working deletion path.
- [ ] Destructive actions require confirmation and report completion.
- [ ] Dashboard makes no unsupported privacy or security claims.

## Delivery Milestones

### Milestone A: Reliable Core
- Items 1-4 complete.
- Timer survives restarts and reconciles after offline Wear operation.

### Milestone B: Configurable Sessions
- Items 5, 7, 13, and 14 complete.
- Automation, cadence, feedback, and ambient behavior are device-verified.

### Milestone C: Productive Workflow
- Items 6, 8, 9, and 10 complete.
- Tasks, goals, insights, export, and system-level controls are usable.

### Milestone D: Complete Wear Experience
- Items 11, 12, and 19 complete.
- Complications, quick actions, and incidents work online and offline.

### Milestone E: Studio and Protection
- Items 15-18 and 20 complete.
- Watch Face Studio, DNS profiles, and privacy controls are release-ready.

## Tracker Maintenance Rules

1. Change an item to `[~]` only when implementation work has started.
2. Change an item to `[x]` only after every acceptance criterion is checked.
3. Record blockers inline and use `[!]`; do not hide them in commit messages.
4. Update the summary counts whenever an item status changes.
5. Add links to tests, screenshots, or device notes beneath the relevant item.
6. Keep unrelated refactors outside feature completion counts.
