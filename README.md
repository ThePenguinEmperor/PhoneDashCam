# PhoneDashCam

Turn an old Android phone into a battery-saving, always-on dashcam.

> Status: the Android app works, but has not had a long drive yet. See [android](android/README.md) and [desktop](desktop/README.md).

## Goals

- **Always-on recording** with the screen on or off, and while other apps (navigation, music) are in front.
- **Aggressive power saving** in standby: stop background drains and keep only what recording needs.
- **Local loop storage** of about one week of footage, oldest clips deleted first.
- **Daily optional sync** to a home PC over [Tailscale](https://tailscale.com/) when on Wi-Fi.
- **Evidence-grade metadata**: burned-in live timestamp, plus timestamp and GPS (when available) in the file metadata.
- **Multi-lens capture**: wide lens for the main view, telephoto lens to capture readable licence plates.
- **History timeline**: stitch short clips into one scrollable timeline.
- **Event view**: jump straight to pinned or detected events.
- **Recut**: join several clips into one video by time range, on the phone.
- **Collision detection** (later): use sensors and video to auto-pin clips where something happened.

## Roadmap

- [x] Recorder: foreground service, clips, loop storage, widest lens
- [x] Time and GPS on the picture and in the file
- [x] Timeline, events, cutting on the phone
- [x] Crash detection and security camera mode
- [x] Encrypted link to one paired PC, app updates from that PC
- [x] PC app: backup, live view, light, events, timeline ([desktop](desktop/README.md))
- [ ] Plate, object and face recognition on the PC: written, not tried yet
- [ ] Recording with a second, sharper lens for plates

## Privacy and secrets

This repo is public. **Never commit** Tailscale IPs or hostnames, passwords, API keys, tokens, or personal data.

- Put your real values in `secrets.properties` (gitignored).
- Copy the template to start: `cp secrets.example.properties secrets.properties`.
- A [gitleaks](https://github.com/gitleaks/gitleaks) check runs on every push and pull request.
- Optional local guard: `pip install pre-commit && pre-commit install`.

Footage stays on the device and your own PC. The app connects only to the PC that you pair.

## License

[GPL-3.0](LICENSE). The first scaffold of this repo was Apache-2.0.

The Android app began as a modified copy of [FadCam](https://github.com/anonfaded/FadCam) by anonfaded (GPL-3.0),
taken at commit `f3d39f0ae7d2d5e5f5cbe3c45f798ad194bab8ae`. It was rewritten in December 2026. It uses AndroidX Media3 and ZXing (both Apache-2.0).
