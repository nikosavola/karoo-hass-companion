# Karoo as a Home Assistant device

## Goal

Make the Karoo show up in Home Assistant as a device of its own, with entities
for its battery, its ride and, while riding, its position. Home Assistant
automations can then react to the bike computer the same way they react to a
phone: warn when the battery is low, start the heating when the rider is close
to home, or pause the vacuum while a ride is running.

This replaces the manual webhook setup of
[ride telemetry](ride-telemetry.md). The ride data, the publish schedule and the
transports stay. What changes is how Home Assistant receives it: through Home
Assistant's own mobile app protocol instead of a webhook the rider has to
create and describe in YAML.

## Scope

- Register the Karoo with Home Assistant's built-in `mobile_app` integration,
  using the sign-in the app already has.
- Report battery, ride state and ride data as sensors of that device.
- Report the Karoo's position as a device tracker, only while a ride is
  recording and only when the rider has switched that on.
- Reuse the ride telemetry publisher, schedule and transports. Keep the
  connection policy, PIN protection and Quick Access unchanged.
- Do not add a Home Assistant integration component, a relay or a cloud
  service. `mobile_app` ships with Home Assistant.
- Do not buffer or replay data across connectivity loss. The device shows its
  last known values, and a sensor that has no value is reported as
  `unavailable`.
- Do not receive anything from Home Assistant through this channel. Quick
  Access keeps doing that.

## User experience

- Settings has one section, **Report this Karoo to Home Assistant**. It is off
  until the rider turns it on and registers the device.
- Registering asks for a device name, defaulting to `Karoo`, and needs the
  signed-in Home Assistant account and direct Wi-Fi, the same as entity
  discovery. Home Assistant then lists the Karoo under Settings, Devices.
- Three switches choose what leaves the Karoo: **Battery and ride state**
  (on once registered), **Ride data** (speed, distance, route progress) and
  **Position while riding**. Position is off by default.
- Settings explains that a registered Karoo sends this data to the rider's
  Home Assistant, which keeps it in its history, and that the webhook it
  receives is the credential for it.
- **Remove registration** forgets the registration on the Karoo and tells the
  rider to delete the device in Home Assistant. The app cannot delete it there.
- The app shows no delivery status while riding. If Home Assistant has
  deleted the registration, the next visit to Settings says so and offers to
  register again.

## Entities

Home Assistant creates the entities from what the app registers. Unique ids are
stable, so renaming or re-registering does not duplicate them.

| Entity | Type | Device class | Unit | Group |
| --- | --- | --- | --- | --- |
| Battery level | sensor | `battery` | % | Battery and ride state |
| Charging | binary sensor | `battery_charging` | | Battery and ride state |
| Ride state | sensor | | | Battery and ride state |
| Elapsed time | sensor | `duration` | s | Ride data |
| Ride distance | sensor | `distance` | m | Ride data |
| Speed | sensor | `speed` | m/s | Ride data |
| Distance to destination | sensor | `distance` | m | Ride data |
| Time to destination | sensor | `duration` | s | Ride data |
| Position | device tracker | | | Position while riding |

- Ride state is `idle`, `recording` or `paused`. Battery level and Charging
  come from Android's battery state, not from the Karoo SDK.
- A ride value the Karoo is not reporting, or that is not valid right now, such
  as the destination values without an active route, is reported as
  `unavailable`. It is never zero and never the last value carried over.
- The position carries latitude, longitude and speed. It needs an accuracy, and
  uses the Karoo's own when it reports one.
- Ride data and position are registered only when their group is on. Switching
  a group off marks its entities unavailable and stops updating them.

## Functional behavior

### Registration

- Registration is `POST {origin}/api/mobile_app/registrations` with the
  signed-in access token. It sends a device id that is generated once, kept in
  the app's encrypted store and reused, an app id, the app name and version,
  the rider's device name, the manufacturer `Hammerhead`, the model `Karoo` and
  the Android version.
- Sign-in, token refresh and error reporting follow the existing Home Assistant
  connection rules. Registration uses direct Wi-Fi, like entity management.
- The response holds a webhook id. Store it in the encrypted store that holds
  the telemetry webhook id today. Do not request payload encryption, because
  the app requires HTTPS.
- Registering again with the same device id replaces the registration and
  invalidates the old webhook id. The app stores the new one and registers its
  sensors again.
- After registration, register each sensor of the enabled groups with
  `register_sensor`, then register the tracker by sending its first location.
  Registration can be repeated safely, so the app repeats it on the next start
  if any step did not finish.

### Publishing

- Updates go to `POST {origin}/api/webhook/{webhook_id}` with no access token.
  Use the same transports and connection policy as Quick Access.
- **Battery and ride state** are sent when they change, and at most once every
  15 minutes otherwise, as one `update_sensor_states` request. A battery change
  smaller than two points is not worth a request.
- **While a ride is recording**, ride data goes out about every 30 seconds with
  the existing schedule, and every ride state change goes out at once. The
  ride-ending document, its retries and the unfinished-ride memory work as they
  do for ride telemetry.
- **Position** is a separate `update_location` request sent with each ride
  data update, only while recording and only when its group is on. No position
  is sent while paused or idle.
- Each request that fails is dropped, with the exception of the one that ends
  a ride. The next update carries current values.
- If Home Assistant answers `410 Gone`, the registration was deleted. Stop
  publishing, keep the rider's settings, and show the registration as removed
  in Settings.
- Per-sensor errors in an `update_sensor_states` response mean the sensor is not
  registered. Register the sensors again once, then retry once.

### Lifecycle

- The extension service that publishes today keeps running through a ride and
  also reports battery between rides, when the Karoo keeps it alive.
- The Karoo system is only connected once at least one group is on.
- The ride-end notification and this service both watch the ride state. They
  keep their own settings and neither depends on the other.

## Security behavior

- The webhook id is a bearer secret, as in ride telemetry. Never log it and
  never send it anywhere but the configured origin.
- The access token is used for registration only. It is never sent to the
  webhook and never put in a log.
- Do not report anything the rider has not switched on. In particular, the
  position is a separate switch, and the app says so in Settings.
- The rider can turn off all reporting at once, which also removes the
  position, and the app then sends nothing.
- Signing out or erasing the account removes the stored webhook id and device id.
- Ignore anything Home Assistant sends back beyond whether the request worked.

## Home Assistant setup

None. Home Assistant needs the `mobile_app` integration, which a default
installation has. The rider signs in once, in the app, and registers.

Automations use the entities directly. For example, a notification when the
battery is low:

```yaml
automation:
  - alias: Karoo battery low
    triggers:
      - trigger: numeric_state
        entity_id: sensor.karoo_battery_level
        below: 20
    conditions:
      - condition: state
        entity_id: binary_sensor.karoo_charging
        state: "off"
    actions:
      - action: notify.mobile_app_your_phone
        data:
          message: "Karoo battery is below 20 percent"
```

## Acceptance criteria

- With reporting off, the app registers nothing and sends nothing, and the
  Karoo system is left alone.
- Registering creates one device named by the rider, with the entities of the
  enabled groups, and registering again creates no duplicates.
- Battery level and Charging follow the Karoo's battery without a ride running.
- A recording ride updates ride state and the ride data entities about every
  30 seconds, and a state change appears at once.
- Destination values are `unavailable` without an active route, and numeric
  once one is followed.
- The device tracker has no position before the first recording ride, moves
  with the ride, stops updating when the ride is paused or ends, and is never
  updated when its group is off.
- A ride that ends while Home Assistant is unreachable is ended as soon as it
  can be, as in ride telemetry.
- Deleting the device in Home Assistant leads to `410` on the next update, no
  further updates, and a clear message in Settings.
- The webhook id and access token appear in no log, setting export, or
  telemetry document.
- Unit tests cover the registration and sensor payloads, the change and
  interval rules for battery, the `unavailable` handling, `410` handling, and
  the position group switch. A physical Karoo and Home Assistant test covers the
  open questions below.

## Open questions

- Whether the Karoo keeps the extension service alive when no ride is running.
  If it does not, battery is only reported during rides and the idle schedule
  has no effect.
- Whether the Karoo's location stream reports an accuracy. If not, the app
  needs a fixed default, which is less honest, or the position needs a
  different accuracy source.
- Whether a Karoo that has no Wi-Fi during a ride can reach Home Assistant
  through the Companion fallback for two small requests every 30 seconds without
  a noticeable effect on its battery.
- Whether Home Assistant accepts the unit `m/s` as a speed in its default
  unit system, or shows it as given.
- Whether to also offer the Karoo as a person's tracker in Home Assistant.
  This is left to the rider, because a GPS source that only runs during rides
  adds noise to presence.

## References

- [Home Assistant mobile app API](https://contributors.home-assistant.io/companion/mobile-app-api/setup/)
- [Sending data from a mobile app](https://contributors.home-assistant.io/companion/mobile-app-api/sending-data/)
- [Mobile app sensors](https://contributors.home-assistant.io/companion/mobile-app-api/sensors/)
- [Ride telemetry](ride-telemetry.md)
