# Phone and Watch Incidents

The existing versioned Room database is authoritative. An incident is identified
by its unique `incidentId`, not a row number, transport attempt or alert. The
phone commits the incident and its outbound status together. The watch stores
only the ID and phone-confirmed outcome. App, reason and notes stay on the phone
unless the user exports them.

## Delivery

- Watch actions use the durable queue described in [Quick Actions](WATCH_QUICK_ACTIONS.md).
  A distraction keeps the original command ID and capture time. Repeated durable
  and fallback deliveries reload the same row without replacing edits.
- New panic triggers and recoveries carry the original event ID and capture
  time inside the v2 command action. Attempts and recovery commands have separate
  delivery IDs. The panic timer session uses that event ID. A recovery received
  first records a pending event; a late trigger cannot reopen it. Recovery for
  another ID does not dismiss the current timer. Repeated taps during active
  panic do not start another recovery.
- A manually requested frustration reminder carries a versioned incident,
  timer session, revision and timestamp. Watch dismissal or taking a break
  queues an outcome on `/incident/outcome`. The timer action is separate.
- The phone sends `id|status` on `/incident/status`. The watch persists it
  before acknowledging the message. Both sides reject stale transitions out of
  a terminal state. Pending details suppress panic alerts. Contextual alerts
  expire after two minutes and are ignored if superseded by a newer session.
  Old context-free phone alerts do not launch new UI; legacy panic still uses
  timer snapshots. Old watch triggers fall back to their command ID. Old
  unscoped recoveries cannot identify a prior incident; update both apps together.

## Editing and Migration

The first phone-committed terminal outcome (closed or dismissed) wins. Editing
notes does not change an existing terminal outcome. The pending questionnaire
advances to the next saved row and does not replace an in-progress draft when
another watch capture arrives. History remains editable after a restart.

Room 4 to 5 assigns deterministic legacy IDs and preserves the original fields.
Resolved rows with notes, target or reason are complete; unresolved rows stay
open and resolved rows without details await review. The 5 to 6 unique index
prevents identity replacement. Unrecognized migration paths fail rather than
destructively recreating the database. No schema downgrade is required.

Automated tests exercise both migrations, duplicates across transports, capture
time, outcome ordering, multiple pending rows, field editing, stale snapshots,
alert expiry and watch preference recreation. Native dialog behavior, actual
offline radio delivery/reconnection and haptic suppression need paired devices.
