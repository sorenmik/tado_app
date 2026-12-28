# Radiators

A private Android app that replaces the tado app for V3+ and older radiator valves. It talks directly to
tado's web API; there is no server of our own.

- **Rooms**: every room with a slider, a window button and "back to schedule" on one screen. Presets on top.
- **Schedules**: Normal (the usual week) and Home (holidays and other days at home) for each room.
- **Setup**: presets, away temperatures, open window, request quota, log.

| Rooms | Schedules | Presets |
| --- | --- | --- |
| <img src="docs/screenshots/rooms.png" width="270" alt="All rooms with a temperature slider each; the bedroom is off because its window is open"> | <img src="docs/screenshots/schedules.png" width="270" alt="The living room's weekday schedule, with a temperature for each part of the day"> | <img src="docs/screenshots/presets.png" width="270" alt="A preset called Evening with a temperature for each room"> |

The screenshots show the made-up home in `tools/mock-tado`.

## Build

```powershell
.\build.ps1            # tests + Radiators.apk
.\build.ps1 -Install   # also installs on the phone connected by USB
```

On Linux or in Git Bash: `./build.sh`, with `--install` and `--mock`. What it needs on Linux is listed at the top
of the file.

The APK is signed with this PC's debug key (`~\.android\debug.keystore`). Android only accepts updates signed with
the same key, so keep that file.

## Things that aren't obvious

**Home is a tado schedule, not a set of overrides.** tado stores three schedules per room ("same every day",
"weekdays/Sat/Sun", "each day") and runs one of them. Normal keeps the one the room was using when the app first read
it, and Home takes one of the others. Switching only changes which one is active, so it keeps working with the phone
off. Before the app first writes to a schedule it stores the original, which Setup can put back.

**Open window.** tado detects windows for free and notifies through its own app; acting on it is the paid part.
`WindowNotificationListener` sees that notification, asks the API which room it is, and switches tado's open window mode
on. That call only works while tado reports the window as open. If it is refused or has no effect, the room is turned
off on a timer instead. After that timer the room follows its schedule, even if a custom preset was active.

**Requests are limited per day** (tado says 100 without a subscription; the real number is in the app's header). There
is no polling, unless "Ask tado every 15 minutes" is chosen for open windows. Opening the app costs 2 requests, a
slider 1, Away 3, Normal and Home about one per room plus 3.
Setting up Home the first time costs about 5 per room.

**The login** is tado's device code flow with the public client ID they publish for hobby projects. Each refresh token
works once, so all refreshing goes through one lock in `TadoAuth` and the new token is saved before use. Unused tokens
die after 30 days; a weekly job prevents that.

**Presets with an end** are ended by the phone. If it is off or offline at that moment, that happens when it is back.

**Each phone has its own presets** and its own idea of which schedule is Normal. Do the first setup on a second phone
while the home is on Normal.

## Trying it without touching the real home

```powershell
node tools\mock-tado\server.js     # a stand-in for tado; test controls are listed at the top of the file
.\build.ps1 -Mock                  # separate app "Radiators (test)" that talks to it from the emulator
```

API reference: <https://github.com/kritsel/tado-openapispec-v2>
