# PowerWatch

PowerWatch is an Android app that watches a Tuya / Smart Life energy-metering breaker over your own Wi-Fi. It shows live power, keeps a history of the units you use, splits those units between your electricity meters, and warns you before a meter passes its unit limit.

It works as an extension to the Smart Life app: you pair the breaker there once, and PowerWatch adds per-meter units, unit alarms, spoken alerts, email reports and QR sharing. Readings come straight from the breaker on your local network and are stored on the phone. The Tuya cloud is optional.

| Home | Live readings | Meters |
|---|---|---|
| <img src="docs/screenshots/home.png" width="240" alt="Home screen with live power"> | <img src="docs/screenshots/live.png" width="240" alt="Power, voltage, current, power factor, today and this month"> | <img src="docs/screenshots/meters.png" width="240" alt="Current cycle of each electricity meter"> |

All figures in the screenshots are sample data.

## Contents

- [Why it exists](#why-it-exists)
- [What it adds to Smart Life](#what-it-adds-to-smart-life)
- [Features](#features)
- [How it works](#how-it-works)
- [Requirements](#requirements)
- [Build and install](#build-and-install)
- [Usage](#usage)
- [How units are counted](#how-units-are-counted)
- [Privacy and security](#privacy-and-security)
- [Limitations](#limitations)
- [Troubleshooting](#troubleshooting)
- [Development](#development)

## Why it exists

It started in a home with a solar inverter and no battery. There, heavy appliances run on two sources together: solar plus the grid, or solar plus a battery. When the grid goes down in the daytime, the lights stay on from solar, so nobody notices. Then someone turns on a geyser, heater or water pump, solar alone cannot carry it, and the inverter trips.

With a smart breaker on the grid line, PowerWatch tells the family that the grid is gone, aloud, and reminds them to switch off heavy appliances.

## What it adds to Smart Life

Keep Smart Life for pairing the breaker and for switching it on or off. PowerWatch adds:

| Addition | What you get |
|---|---|
| **Units per electricity meter** | One breaker, up to 10 meters. Units are split by your monthly switch days and bill cycle. |
| **Unit alarms** | A soft alarm, an alarm and a limit for each meter, so you can switch before the bill jumps. |
| **Spoken alerts** | The phone says aloud, in Urdu, when the power goes and when it returns, and reminds you to switch off heavy appliances. |
| **Email** | An email at each unit alarm, and a daily report. |
| **QR sharing** | Other phones join by scanning a code. They need no Tuya account and read the breaker directly. |
| **Local readings and history** | Live readings work without internet, and history is kept on your phone for as long as the app is installed. |

PowerWatch is an independent project. It is not made or endorsed by Tuya.

## Features

**Live monitoring**
- Power, voltage, current, calculated power factor and breaker state (on or off).
- A permanent notification with the current power, and a graph of the last hour.
- Finds the breaker again if the router gives it a new IP address.
- Starts again after the phone reboots, if monitoring was on.

**History**
- Hourly bars for a day, daily bars for a week or month, and month-by-month totals.
- A weekly summary of your high-usage hours.
- Energy used while the app was not running is worked out from the breaker's own counter and marked as estimated.
- **Sync from Tuya cloud** fills in missed hours from the last 7 days, up to yesterday.

**Electricity meters**
- Up to 10 meters per breaker, for homes that switch between meters during the month.
- Each meter has a monthly switch-on day and time, switch-off day and time, and reading day. Cycles repeat by themselves.
- Units per meter for the current cycle and every earlier one, with a daily breakdown.
- Soft alarm, alarm and limit per meter (150, 180 and 200 units by default). Each can be changed or left empty.
- Optional bill reference ID, and the number on the meter at the last reading.

**Alerts**
- Notification when the breaker goes offline or comes back, or is switched on or off.
- Spoken alert in Urdu when the breaker switches off or stops responding: "Light chali gayi hai. Geyser, heater aur pump band kar dein". When power returns: "Light aa gayi hai".
- Notification and email when a meter reaches its soft alarm, alarm or limit, once per level per cycle.
- Daily HTML report by email at a time you choose.

**Sharing**
- Add the breaker to other phones with a password-protected QR code, or paste the code as text.
- Each phone then connects to the breaker by itself. See [what is and is not shared](#6-share-with-another-phone).

## How it works

```mermaid
flowchart LR
    B[Tuya breaker] -- "live readings over Wi-Fi" --> P[PowerWatch]
    P --> D[(History on this phone)]
    D --> M[Units per meter and cycle]
    M --> N[Notifications and alarms]
    M --> E[Emails through your SMTP account]
    P --> V[Spoken on/off alert]
    C[Tuya cloud] -. "only when you tap Sync or fetch the key" .-> D
```

1. **Direct connection.** The phone connects to the breaker's IP address on your Wi-Fi and decrypts its data with the local key. Live readings do not pass through a server and need no internet.
2. **The connection stays open.** The breaker sends changes as they happen, so the app does not wait for the next poll to notice that the breaker was switched. A check every 5 seconds confirms that the breaker is still there.
3. **Readings are saved at the polling interval:** every 30 seconds by default, adjustable from 10 seconds to 5 minutes.
4. **Offline detection.** After 15 seconds of silence the app tries to reconnect. If that fails, it reports the breaker as offline, then keeps retrying and looks for a new IP address.
5. **Units** come from the breaker's own energy counter. If the phone was away, the counter shows how much was used in the meantime, and the app spreads it over the missed hours as an estimate.
6. **Meters** are worked out from the saved history each time, so a sync or a change of switch days updates past cycles too. Unit alarms are checked about once a minute.

**Where the data comes from**

| Data | Source | Internet needed |
|---|---|---|
| Live power, voltage, current, on/off | Breaker, over Wi-Fi | No |
| Charts, totals and meter cycles | Database on the phone | No |
| Missed hours, last 7 days | Tuya cloud, when you tap **Sync** | Yes |
| Local key (optional shortcut) | Tuya cloud, when you tap **Fill local key** | Yes |
| Alarm emails and daily report | Phone, through your SMTP account | Yes |

**How long it is kept:** detailed readings for 2 hours, per-minute power for 30 days, alerts for 180 days, and hourly and daily units until you remove the device or the app.

## Requirements

- Android 8.0 (API 26) or later, on the same Wi-Fi as the breaker.
- A Tuya / Smart Life metering device that uses local protocol 3.3, 3.4 or 3.5.
- The device's **local key**. See [Getting the local key](docs/getting-the-local-key.md).
- To build: JDK 17 and the Android SDK.
- For email: an SMTP account. With Gmail, use an [app password](https://support.google.com/accounts/answer/185833).

## Build and install

1. Clone the repository and create your private settings file:

   ```sh
   git clone git@github.com:muhammadadil0006/tuya-extension.git
   cd tuya-extension
   cp .env.example .env
   ```

2. Fill in `.env`. Every value is optional, but email works only with the SMTP values set.

   | Key | Meaning |
   |---|---|
   | `SMTP_HOST`, `SMTP_PORT` | Mail server. Port 465 uses SSL; any other port uses STARTTLS. |
   | `SMTP_USER`, `SMTP_PASS` | Mail account and password |
   | `EMAIL_FROM` | Sender shown on emails |
   | `ALERT_EMAIL_TO` | Default recipient. Empty means `SMTP_USER`. Can be changed in the app. |
   | `TUYA_ACCESS_ID`, `TUYA_ACCESS_SECRET` | Tuya cloud project keys, for Sync and for fetching the local key |
   | `TUYA_API_HOST` | Tuya data centre, for example `openapi.tuyaeu.com` |

3. Build, then install on a phone with USB debugging turned on:

   ```sh
   export JAVA_HOME=/path/to/jdk-17
   export ANDROID_HOME=/path/to/android-sdk
   ./gradlew assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

> **Warning:** the values in `.env` are compiled into the APK, and anyone who has the APK can extract them. `.env` and APK files are git-ignored. Do not share an APK built with your own keys.

## Usage

### 1. Add the breaker

<img src="docs/screenshots/add-device.png" width="240" align="right" alt="Add device screen">

1. Tap **+** on the home screen.
2. Tap **Find devices on my Wi-Fi** and choose your breaker, or type its device ID and IP address.
3. Enter the 16-character local key. If you added Tuya cloud keys, **Fill local key from Tuya cloud** does this for you.
4. Choose the protocol version. Newer devices usually use 3.5.
5. Tap **Test connection**, then **Save device**.
6. Turn on **Live monitoring** on the home screen.

If another phone already has the breaker, tap **Join from QR code** instead.

<br clear="right">

### 2. Keep it running in the background

Phone makers often stop background apps. For reliable alerts:

- In **Settings**, tap **Allow background activity**.
- Leave **Sleep when screen is off** turned off. While it sleeps, the app sends no live alerts.
- On Realme and similar phones, also set the app's battery use to unrestricted and lock it in the recent-apps screen.

### 3. Set up your electricity meters

Open the breaker, tap **Set up meters** and enter how many you have. Then tap a meter and choose **Set** or **Change** under **Every month**.

| Meter details | Switch days | Cycle breakdown |
|---|---|---|
| <img src="docs/screenshots/meter-detail.png" width="240" alt="Meter screen"> | <img src="docs/screenshots/switch-days.png" width="240" alt="Dialog for the monthly days and times"> | <img src="docs/screenshots/cycles.png" width="240" alt="Cycles with daily units"> |

- **Switched on / Switched off:** the day of the month and the time. With two meters, setting one sets the other to match.
- **Meter reading:** the day the biller reads the meter. A new cycle starts on this day. Without it, the cycle starts on the switch-on day.
- **One meter that is always on:** set only the reading day.

**Example:** Meter 1 is on from the 5th to the 20th, Meter 2 from the 20th to the 5th, and both are read on the 6th. The cycle that starts on 6 December then contains:

| Meter | Days counted |
|---|---|
| Meter 1 | 6 to 19 December, and 5 January |
| Meter 2 | 20 December to 4 January |

Alarm levels, the reference ID and the meter number are under **Limits and bill**. If you enter the number on the meter at the last reading, the app shows what the meter should read now.

### 4. Look at your usage

| Charts and sync | Month by month |
|---|---|
| <img src="docs/screenshots/charts.png" width="240" alt="Hourly usage chart and the sync button"> | <img src="docs/screenshots/history.png" width="240" alt="Monthly totals"> |

- Switch between **Day**, **Week** and **Month**, use the arrows to go back, and tap a bar for details.
- Pale dashed bars are estimates.
- **Sync from Tuya cloud** needs cloud keys, from `.env` or typed in **Settings**. Keys typed in the app are used first. Syncing replaces estimated hours, keeps hours measured live, and updates the meter totals.

### 5. Set up alerts and email

| Settings | Notifications | Daily report |
|---|---|---|
| <img src="docs/screenshots/settings.png" width="240" alt="Settings screen"> | <img src="docs/screenshots/notifications.png" width="240" alt="List of alerts"> | <img src="docs/screenshots/daily-report.png" width="240" alt="Daily email report"> |

- **Voice announcement** is off by default. Turn it on, choose how many times it repeats (3 by default) and the gap between repeats, and tap **Test voice**. It plays at the phone's alarm volume. **Also speak when the breaker stops responding** is on by default, because most power cuts look like that. It stays silent when the phone's Wi-Fi drops or changes, or the router stops answering. Without an Urdu voice on the phone, the phrase is read in English letters.
- **Email alerts:** enter an address and tap **Save & send test**.
- **Daily report:** turn it on and choose a time. **Send now** sends one immediately. It contains today's units, the meter in use, each meter's month and cycle, and the last 7 days.
- The bell on the home screen lists all alerts from the last 180 days.

### 6. Share with another phone

1. Open the breaker and tap **Share with another phone (QR)**.
2. Confirm your screen lock, choose a password of at least 6 characters, and tap **Show QR code**.
3. On the other phone, install PowerWatch, tap **+**, then **Join from QR code**. If scanning fails, copy the code as text and use **Paste share code instead**.
4. Enter the password and tap **Join**. This fills in the breaker's details. Then tap **Test connection**, **Save device**, and turn on **Live monitoring**.

Tell the other person the password separately, not together with the code.

| Shared by the code | Not shared |
|---|---|
| Breaker name, device ID, IP address, local key and protocol settings | Past history, meter setup, alarm levels, email settings and Tuya cloud keys |

Each phone keeps its own history and sends its own alerts, so set up the meters on every phone that needs them. If email is on in several phones, each one sends its own emails. All phones must be on the breaker's Wi-Fi.

To take access away, pair the breaker again in Smart Life. That changes the local key for everyone.

## How units are counted

- 1 unit = 1 kWh.
- Usage comes from the breaker's own energy counter, not from adding up power readings, so a gap in monitoring does not lose units.
- On a day when meters are switched, the day's units are split at the switch time using hourly data. The hour of the switch is divided evenly by minutes.
- The reading day is the first day of the new cycle, counted from midnight.
- In shorter months, days 29 to 31 mean the last day of the month.
- The app warns you when some days of a cycle were not recorded, because the real number is then higher.

## Privacy and security

- Readings and history stay on the phone. Android backup is turned off for the app.
- The Tuya cloud is used only when you sync, fetch a local key or save cloud keys.
- Emails go through the SMTP account you set up, directly from the phone.
- A Tuya secret typed in the app is encrypted with the Android Keystore. Values from `.env` are not encrypted in the APK.
- The app never switches the breaker on or off.

## Limitations

- The phone must be on the same Wi-Fi as the breaker for live readings.
- Some breakers accept only a few local connections at a time, so very many phones may not all connect.
- The breaker and the electricity company's meter can differ slightly, so treat the units as a close estimate of the bill.
- The router must stay on during a power cut, for example on solar or a UPS. If it turns off too, you get an offline notification but no spoken alert, because the app cannot tell that from the phone leaving home.
- A breaker that stops responding while the phone's Wi-Fi and the router still work is treated as a power cut. If only the breaker loses its Wi-Fi, that looks the same and is spoken too.
- Android may delay the daily report by up to an hour while the phone is idle.
- Tuya keeps device logs for about 7 days, so older gaps cannot be filled.
- Switch days repeat every month. A one-off change cannot be entered separately.

## Troubleshooting

| Problem | What to try |
|---|---|
| Breaker shows **Offline** | Check that the phone is on the same Wi-Fi and that the breaker has power. |
| **Test connection** fails | Try another protocol version and check the local key. The key changes when the device is paired again in Smart Life. |
| Power shows "—" after opening | Wait up to a minute for the breaker to send a reading. |
| Alerts are late or missing | See [Keep it running in the background](#2-keep-it-running-in-the-background). |
| "This build has no mail server" | Add the SMTP values to `.env` and build again. |
| Sync fails | Check the Tuya keys and data centre, and that the project's IoT Core service has not expired. |

## Development

The app is written in Kotlin with Jetpack Compose, Room, coroutines and WorkManager.

| Path | Contents |
|---|---|
| `app/src/main/kotlin/com/powerwatch/tuya` | Tuya local protocol, device discovery and decoding |
| `.../cloud` | Tuya cloud client and history sync |
| `.../data` | Database, settings, meter cycles and report |
| `.../service` | Background monitoring, notifications, voice and email |
| `.../ui` | Screens |
| `tools/fake_device.py` | Simulated protocol 3.5 breaker for testing without hardware |
| `docs` | [Local key guide](docs/getting-the-local-key.md), and the original [design](docs/spec.md) and [plan](docs/plan.md) |

Run the unit tests, lint and a debug build:

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```
