# Ride telemetry device test

Two things can only be checked on a Karoo: whether the Karoo keeps the app's
extension service running through a ride, and which unit it reports estimated
time to destination in. This plan covers both and the end-to-end behavior.

## Prepare Home Assistant

Add the webhook and template sensors from
[Ride telemetry](ride-telemetry.md#home-assistant-setup) with a throwaway
webhook ID, and reload template entities. To read whole documents during the
test, also give the ride state sensor an attribute `document: "{{ trigger.json }}"`.

Post a document by hand before involving the Karoo:

```sh
curl -sS -X POST 'https://your-home-assistant.example/api/webhook/karoo-ride-status-TEST' \
  -H 'Content-Type: application/json' \
  -d '{"ride_state":"recording","elapsed_seconds":3720,"distance_m":28450.2,"speed_mps":6.8,"distance_to_destination_m":8400.0,"eta_seconds":1560,"sent_at":"2026-10-12T14:32:00Z"}'
```

Every sensor should show its value. Post the same document without the two
destination fields. Those sensors should fall back to `none` instead of keeping
the old numbers. If Home Assistant rejects that text state, the arrival
automation needs a different guard.

## Install and configure

1. Build with `./gradlew assembleDebug` and install with `adb install -r`. A
   debug build replaces a release install only after uninstalling it, which
   erases the saved sign-in, PIN and Quick Access actions.
2. Open the app once, so Android takes it out of the stopped state.
3. Sign in, finish onboarding, then turn on **Send ride data to Home
   Assistant** in Settings and save the webhook ID.

To read logs, turn on USB or wireless debugging in the Karoo's developer
options and run `adb logcat -s KarooHassTelemetry`. If wireless pairing fails
with `protocol fault`, the pairing code is usually wrong. The log never contains
the webhook ID.

## Check the service is bound

With telemetry on, ask Android who holds the service, before and during a ride:

```sh
adb shell dumpsys activity services com.karoohass
```

A `RideEndExtension` record during the ride means the Karoo keeps it alive. A
record before the ride but none during it means the Karoo binds for discovery
and then drops the service, so telemetry needs a keep-alive. No record at all
means the Karoo never starts it.

## Ride

Start a ride with an active route and watch Developer Tools, States.

| # | Do | Expect |
| --- | --- | --- |
| 1 | Start recording | A document within about 30 seconds, with `ride_state` `recording` |
| 2 | Ride for five minutes | A document about every 30 seconds with rising `elapsed_seconds` and `distance_m` |
| 3 | Compare `eta_seconds` with the Karoo's own time to destination | Same magnitude and within a few seconds |
| 4 | Open the Karoo's ride screen | Documents keep arriving |
| 5 | Pause, then resume | One `paused` document, silence, then updates again |
| 6 | Leave the route, then rejoin | Destination fields disappear while off route and return on rejoining |
| 7 | End the ride | One `idle` document and nothing after it |
| 8 | Switch Wi-Fi off for a minute, then on | No crash, and documents resume |
| 9 | Turn telemetry off mid-ride, then on | Publishing stops, then resumes promptly |
| 10 | Run `adb shell am force-stop com.karoohass` mid-ride, keep riding, then end the ride | The ride ending still arrives |

A ride without a route should also be tried once. Its documents should have no
destination fields.

## If nothing arrives

1. Post a document by hand again. If that fails, the problem is in Home
   Assistant.
2. Check that telemetry is on, the ride is recording and the Karoo is on Wi-Fi.
   With the Wi-Fi-only policy, nothing is posted without it.
3. Read the log. No `telemetry runner started` line means the Karoo never
   started the service. `webhook answered HTTP 404` means the webhook ID does
   not match a trigger in Home Assistant. `the Karoo stopped reporting TYPE_...`
   means that field stays out of later documents until the ride is subscribed
   again.

## Record the results

Write the answers into the open questions of
[Ride telemetry](ride-telemetry.md#open-questions) and the current limitations
in [Current implementation](../current-implementation.md#current-limitations).
