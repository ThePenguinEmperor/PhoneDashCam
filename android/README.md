# DashCam

Turns an old Android phone into a dash cam. It works alone, or together with the PC app in `dashcam-desktop`.
It talks to nothing except the one PC you pair, on the home network or over Tailscale.

- Record: live view, start and stop, pin an event, status.
- History: all clips as one timeline. Cut a part and save it as one file.
- Events: pinned moments and saved parts.
- Settings: lens, resolution, format, clip length, storage, days to keep, overlay, sound, crash detection, security camera, your PC.
- Security camera: saves only movement and bumps, with the ten seconds before.

Recording goes on behind other apps and with the screen off. Old clips are deleted to make room; pinned and saved ones are kept.

## Build

    ./gradlew :app:assembleDebug

Needs Java 17 and Android SDK 36. Runs on Android 8 and later.

## Layout

- `data`: clips, names, pins, clean-up, settings.
- `engine`: camera, drawing, encoding, files.
- `safety`: crash, movement and phone checks, armed hours.
- `link`: pairing, the encrypted link to the PC, updates.
- `ui`: the four screens.

## Licence

GPL-3.0, see `LICENSE`. Began as a fork of FadCam by anonfaded; the code has since been rewritten.
