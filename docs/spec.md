# PowerWatch – design spec

Personal Android app that monitors Tuya/Smart Life energy-metering devices over the
**local network** (no cloud at runtime), shows live power, a 1-hour graph, total and
month-by-month consumption, and keeps a persistent notification with current watts.
All history is stored on the phone.

## Decisions (agreed with the user)

| Topic | Decision |
|---|---|
| Platform | Native Android, Kotlin, Jetpack Compose, Room |
| Data source | Tuya LAN protocol (TCP 6668). Cloud used **once** only, to fetch each device's local key. |
| First device | "main breaker" – Tuya DIN-rail breaker with metering, protocol **3.5** (observed via LAN scan) |
| Poll interval | Default 30 s, configurable 10 s – 5 min |
| Storage | Tiered: raw readings 2 h, 1-minute buckets 30 days, daily kWh forever |
| Monthly totals | Sum of daily kWh deltas taken from the device's cumulative counter |
| Poller on/off | Master switch in app + Pause/Resume action in the notification; per-device enable switch; state survives reboot |
| Breaker relay on/off | **Out of scope** (main breaker – would cut the whole house). Revisit later behind a confirmation. |

## Components

1. `tuya/` – protocol codec (3.3 / 3.4 / 3.5), session negotiation, TCP client, UDP discovery.
2. `cloud/` – optional one-time local-key import via Tuya OpenAPI.
3. `data/` – Room entities/DAOs, `ReadingRepository` (ingest, rollups, pruning), settings.
4. `service/` – `PollerService` (foreground, `specialUse`), notification, boot receiver.
5. `ui/` – Compose screens: device list, add device, device detail (live values, 1 h graph, today/month kWh), month history, settings.

## Data flow (every poll)

poll device → decode DPs (W, A, V, kWh counter) → insert raw row → update minute bucket →
add counter delta to today's row → update notification → hourly prune.

## Error handling

- Unreachable → exponential back-off, notification shows "Offline · last X W at hh:mm", graph shows gap.
- IP changed → rediscover by device id via UDP broadcast.
- Bad key / handshake failure → surfaced as "check local key / re-pair".
- Counter decreases (reset) → new baseline, never negative usage.

## Known risks

- Some phone makers' battery managers may kill the service → app prompts for battery-optimisation exemption.
- Cloud key import is untested against the live Tuya API until the user supplies developer credentials.
- Phone off the home Wi-Fi ⇒ no data (by design of local-only).
