# 0111. Phase 07, step 2: bring back "Tell the head unit about calls" (`callsToHu`)

Date: 2026-12-05

## Context

Audit (phase 01, P1): the `callsToHu` box in "Sound" affected nothing. `PhoneCalls` (TelephonyManager, API 31+ with
`READ_PHONE_STATE`) was given to `CarLifeSession` only on the AA host path; after the AA stack was removed (`cf9000b`)
only the desktop session remained, and since the fork (`fda2621`) it had received `CallStateSource.NONE`. Why NONE is
unknown; the commit gives no reason. The "Phone" permission was still requested.

Options: reconnect the wire or remove the box together with the permission. The owner chose to reconnect.

## Decision

`BridgeService.startSession` passes `PhoneCalls(this, aaPrefs.callsToHu)` instead of `CallStateSource.NONE`. The call
logic in the session and the bridge does not change:

- box off (the default) or no permission — no subscription, everything as now;
- on — the bridge knows about the call (`onPhoneCallState`), but mutes MEDIA and sends the head unit `MODULE_STATUS
  PHONE` + `TELE_STATE_CHANGE_*` only on VW CNS2 Delphi and VW CNS3 20082122 (`huReportsCalls`, h425/h428/h1239); other
  head units get only a log line.

## Consequences

- Needs a car test with the box ticked: incoming, talking, hang-up; on the e:NS1 only a log line is expected.
- The box caption promises "tells the car" more broadly than it is (VW only). Refining the text or extending the head-unit
  list is a separate decision after the test.
