# TCW Control

Android app that monitors and controls Teracom TCW devices over HTTP. It polls each device's
`status.xml` (with optional basic authentication) and shows sensors, analog/virtual inputs,
digital inputs and relays, with alarm values in red.

## Features

- Device list with online/offline/alarm status, search, collapsible groups and drag-to-reorder
- Device screen with sensors, inputs, channels and relay control
- Alarm notifications from a background monitor, with a selectable check interval
- Alarm log of when each alarm started and cleared
- Export and import of the device list as a file or a QR code
- Settings page to turn features on and off (alarm notifications, alarm log, relay confirmation, intervals)
- Network traffic statistics per device
- Light and dark theme
- Plain HTTP only (see the Security Notice in the app); HTTPS devices are left for a later app
- Product Lifecycle and Security notices on the first start after an update, and in Settings → About
- Takes over the devices and passwords of the previous TCW Control app (3.x), then deletes its files

## Modules

- `core` — plain Kotlin/JVM. The common `DeviceStatus` model, the `status.xml` parsers and the
  HTTP client. No Android dependencies, so the parsers are unit tested on the JVM.
- `app` — Jetpack Compose UI: device list, add/edit device, device details with relay control.

## Supported devices

| Layout | Detected by | Models tested | Relay command |
|---|---|---|---|
| Modern (fw 2.x) | `<DeviceInfo>` | TCW241, TCW220, TCW210TH | `status.xml?ron=n` / `rof=n` / `rpl=n`, n = 1,2,4,8 |
| Modern layout, classic commands | `<DeviceInfo>`, model TCW240* | TCW240B (fw 1.19) | `status.xml?rN=1` / `rN=0` / `plN=1` (verified) |
| Channels (fw 3.x) | `<DeviceInfo>` + `<CH>` | TCW242, TCW260 | not supported in 4.1 (shown as "not supported"); the parser stays for the HTTPS app |
| Classic CM | `<Device>` | TCW181B-CM, TCW122B-CM | `status.xml?rN=1` / `rN=0` / `plN=1` |

Sample files for every model are in `core/src/test/resources`. To support a new model, add its
`status.xml` there and a test in `StatusParserTest`; if its layout differs from both families,
add a parser next to `ModernParser` and `ClassicParser`.

## Build

```
./gradlew :core:test :app:assembleDebug
```

The GitHub Actions workflow runs the same command and uploads the debug APK as an artifact.

The latest debug APK from `main` is published as the `latest` pre-release:
https://github.com/smanev79/TCWControl/releases/download/latest/TCWControl-debug.apk
