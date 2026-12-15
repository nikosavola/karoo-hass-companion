# Ride telemetry to Home Assistant

> The manual webhook and YAML setup below is replaced by [Karoo as a Home
> Assistant device](karoo-device.md), which delivers the same ride data through
> Home Assistant's mobile app integration. The ride data, schedule and transport
> behavior described here still apply.

## Goal

Let a rider publish their ride state and estimated time of arrival to Home
Assistant while a ride is recording, so Home Assistant automations can act on
the ride, such as preparing the home or notifying someone that the rider is
about to arrive.

This reverses the direction of the rest of the app: Quick Access pulls state
from Home Assistant and sends home actions to it, while telemetry pushes ride
data out to Home Assistant. The rider chooses their own Home Assistant
automation to decide what the data means.

## Scope

- Publish ride telemetry from the Karoo to a Home Assistant webhook while a
  ride is recording.
- Cover ride state, elapsed time, distance, speed, distance to destination and
  estimated time to destination.
- Require the rider to enable the feature and to configure their own webhook
  path explicitly. Nothing is published until both exist.
- Keep the app's existing control behavior, connection policy, transports and
  PIN protection unchanged.
- Do not show ride data in the app, on a Karoo data field, in a map layer, or
  in the FIT file. The app publishes telemetry and the rider's Home Assistant
  presents it.
- Do not buffer, queue, or replay telemetry across connectivity loss or
  restart. Telemetry is live ride data with no offline history.
- Do not publish ride data after a ride ends beyond a single final state.
- Do not add a project-operated relay, cloud service, or Home Assistant
  integration component to Home Assistant.

## User experience

- Ride telemetry is off until the rider enables it in Settings and enters the
  webhook path they created in Home Assistant.
- Settings explains that ride data leaves the Karoo for the rider's Home
  Assistant while a ride is recording, and that the webhook path is the only
  credential protecting it.
- Enabling or disabling telemetry, and changing the webhook path, takes effect
  during a ride without restarting the app.
- The rider's Home Assistant receives a small JSON document roughly every 30
  seconds during a recording ride, plus one document on each ride state change,
  one when the ride ends, and one when a ride is picked up again after a lost
  ride state.
- The app does not show telemetry status, delivery success, or a live
  indicator. A failed publish is not surfaced as an app error, because the
  rider is not looking at the app while riding.

## Functional behavior

### Ride data

- Consume ride state from the Karoo's `RideState` event and the logged fields
  from the Karoo's streaming data types.
- Report ride state as `idle`, `recording` or `paused`.
- Report `elapsed_seconds` from the ride's elapsed time, `distance_m` from the
  ride distance, and `speed_mps` from the current speed.
- Report `distance_to_destination_m` and `eta_seconds` only while the Karoo
  reports an active navigation route and the rider is on route. Omit both
  fields otherwise, rather than publishing a zero or a stale value.
- Omit any field whose data type is not currently streaming, and never
  substitute a fabricated or carried-over value for a missing one.
- Treat a field the Karoo reports an error for as no longer streaming, so it
  disappears from later documents instead of keeping its last value alive. The
  Karoo system drops that subscription, so the field stays missing for the rest
  of that subscription and returns only once the ride is subscribed again. If
  the Karoo reports an error for the ride state itself, stop publishing rather
  than repeating a ride state that may no longer be true.

### When to publish

- Publish only while a ride is recording or paused. Never publish while the
  ride is idle, except for the single document described below.
- Publish at most once every 30 seconds while the ride is active. A ride state
  change is published immediately, and resets the 30 second interval. A
  resubscribe after a lost ride state reports the ride again promptly, so a gap
  in reporting is followed by a fresh document rather than a longer silence.
- Measure the interval on a monotonic clock, so a clock correction during a
  ride cannot stretch or collapse it.
- A paused ride reports the pause and then stays quiet until it resumes, since
  nothing about the ride changes while it is paused.
- Publish one final document with ride state `idle` when the ride ends, then
  stop publishing until the next ride.
- Remember the ride Home Assistant was last told is running and has not been
  told has ended, and remember only documents Home Assistant accepted. That way
  a service restart mid-ride, or a ride that ends while the Karoo cannot reach
  Home Assistant, still produces a document that ends the ride.
- Offer a ride ending that Home Assistant did not accept again, on the next
  ride update or the next subscription, no more often than the publish interval
  and only a few times, so a ride left switched on all afternoon does not keep
  retrying it. A ride that ends while Home Assistant is unreachable for the
  whole ride-ending attempt, with no later ride update and no restart of the
  service, is the one case that stays unfinished: Home Assistant keeps the ride
  as running until the next ride reports itself.
- Publish nothing when telemetry is disabled, when no webhook path is
  configured, when the Home Assistant origin is unset, or before the first
  ride data arrives.
- A publish that fails is dropped. The next interval publishes fresh data.
  Do not retry, queue, or back off, with one exception: the document that ends
  a ride has nothing later to correct it, so it is attempted a few times before
  being given up on.

### Transport

- Send telemetry with the same HTTP transports and the same connection policy
  the rider selected for Quick Access. Wi-Fi-only riders publish over direct
  Wi-Fi only; fallback riders may use the Hammerhead Companion path.
- Do not publish when the selected transport is unavailable. The next interval
  tries again.
- Use the origin already configured for Home Assistant. Telemetry never uses a
  separate host.

### Serving the data

- The app targets a Home Assistant webhook: `POST {origin}/api/webhook/{id}`.
- The rider configures the webhook path in Settings and creates the matching
  webhook trigger in Home Assistant. The app ships no Home Assistant
  integration, entity, or automation.
- The request body is a small JSON object:

  ```json
  {
    "ride_state": "recording",
    "elapsed_seconds": 3720,
    "distance_m": 28450.2,
    "speed_mps": 6.8,
    "distance_to_destination_m": 8400.0,
    "eta_seconds": 1560,
    "sent_at": "2026-10-12T14:32:00Z"
  }
  ```

- `sent_at` is the Karoo's own clock in UTC. Fields with unknown values are
  omitted from the object.
- Units are fixed metric in the payload: metres, metres per second, seconds,
  and a UTC timestamp. Presenting miles or kilometres is Home Assistant's job.
- Send `Content-Type: application/json`. Do not send the Home Assistant access
  token; a webhook needs no authorization.

### Ride lifecycle

- Telemetry runs in the app's existing Karoo extension service, the one that
  powers the ride-end shortcut, and not in the app's activity. The Karoo keeps
  that service alive through a ride whether or not the app's own screens are
  open, so a rider on the Karoo's ride screen still publishes telemetry.
- Read the ride from the Karoo system only once the rider has switched
  telemetry on, so an installation that never uses the feature leaves it alone.
- Subscribe to the ride again after the Karoo stops reporting the ride state, so
  a ride that outlasts a lost ride state still reports the rest of itself.
- Telemetry is independent of PIN protection and of whole-app lock state. PIN
  protection governs on-device control actions; ride telemetry is governed by
  its own explicit setting.
- Read settings from the same store the app's screens write, so a change made
  in Settings applies without restarting the Karoo.

## Home Assistant setup

The rider adds a webhook receiver to Home Assistant and configures the app
with the same webhook path. Everything below lives in the rider's own Home
Assistant; the project ships nothing to it.

A trigger-based template entity keeps the posted values as sensors. It has to
be YAML: Home Assistant cannot create trigger-based template entities in the
UI. Add it to `configuration.yaml` or a file included from it, then reload
template entities from Developer Tools.

```yaml
template:
  - triggers:
      - trigger: webhook
        webhook_id: karoo-ride-status-REPLACE-WITH-A-LONG-RANDOM-SECRET
        allowed_methods: [POST]
        local_only: false
    sensors:
      - name: Karoo ride state
        unique_id: karoo_ride_state
        state: "{{ trigger.json.ride_state }}"
        attributes:
          sent_at: "{{ trigger.json.sent_at }}"
      - name: Karoo elapsed time
        unique_id: karoo_elapsed_time
        state: "{{ trigger.json.elapsed_seconds | default('none') }}"
        unit_of_measurement: s
        device_class: duration
      - name: Karoo distance
        unique_id: karoo_distance
        state: "{{ trigger.json.distance_m | default('none') }}"
        unit_of_measurement: m
        device_class: distance
      - name: Karoo speed
        unique_id: karoo_speed
        state: "{{ trigger.json.speed_mps | default('none') }}"
        unit_of_measurement: m/s
        device_class: speed
      - name: Karoo distance to destination
        unique_id: karoo_distance_to_destination
        state: "{{ trigger.json.distance_to_destination_m | default('none') }}"
        unit_of_measurement: m
        device_class: distance
      - name: Karoo ETA
        unique_id: karoo_eta
        state: "{{ trigger.json.eta_seconds | default('none') }}"
        unit_of_measurement: s
        device_class: duration
```

Then an automation can act on those sensors. This one announces the last ten
minutes of the ride:

```yaml
automation:
  - alias: Rider almost home
    triggers:
      - trigger: numeric_state
        entity_id: sensor.karoo_eta
        below: 600
    actions:
      - action: notify.mobile_app_your_phone
        data:
          message: "Rider is about 10 minutes from home"
```

What the rider needs to know:

- `local_only: false` is required. Home Assistant webhook triggers are
  local-only by default, and a Karoo posts over the internet.
- The webhook ID is the only credential, and a webhook ID can be used by one
  webhook trigger at a time. The automation itself triggers on the sensors.
- The app sends `Content-Type: application/json`, which is what makes the body
  available to a template as `trigger.json`.
- A ride without an active route leaves the destination sensors at the text
  states their templates default to. That is deliberate: Home Assistant treats
  `unknown` as arming a numeric state trigger, so a text state keeps the
  arrival automation from firing on a ride that has no destination.

## Security behavior

- Treat the webhook path as a bearer secret: anyone who knows it can post to
  the rider's Home Assistant. Never log it, never include it in an error
  message, and never send it anywhere other than the configured origin.
- Store the webhook path in the app's encrypted store rather than in plain
  settings.
- Require the same validated HTTPS origin the app already uses. Never derive
  the telemetry origin from the ride, the network, or an unvalidated input.
- Do not include the access token, refresh token, PIN, Home Assistant entity
  state, or any Quick Access configuration in a telemetry document.
- Publish ride data only. Never translate an inbound Home Assistant response
  into an action, a state change, or a control.
- Bound the response body the same way the existing transports do, and never
  act on response content.
- Do not persist telemetry documents on the Karoo.

## References

- [Karoo SDK data types](https://github.com/hammerheadnav/karoo-ext/blob/master/lib/src/main/kotlin/io/hammerhead/karooext/models/DataType.kt)
- [Karoo SDK events](https://github.com/hammerheadnav/karoo-ext/blob/master/lib/src/main/kotlin/io/hammerhead/karooext/models/KarooEvent.kt)
- [Home Assistant webhook trigger](https://www.home-assistant.io/docs/automation/trigger/#webhook-trigger)

## Open questions

- Karoo streaming field units for `TIME_TO_DESTINATION` are documented by the
  SDK only through its display formatting. The implementation treats the value
  as seconds and this needs confirmation on a physical Karoo.
- Whether the Karoo keeps an extension service that registers no data types
  running through a whole ride needs confirmation on a physical Karoo. The
  ride-end shortcut relies on the same thing. Telemetry adds no data field, map
  layer, or device scan.
