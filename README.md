# PhoneDashCam

Turn an old Android phone into a battery-saving, always-on dashcam.

> Status: early planning. No app code yet. Contributions and ideas welcome.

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

1. Survey existing open-source Android dashcam projects to reuse as a base.
2. Core recorder: foreground service, segmented clips, loop storage.
3. Timestamp overlay and GPS/time metadata.
4. Power-saving standby mode.
5. Timeline and event views, recut tool.
6. Tailscale sync to PC.
7. Multi-lens capture (wide + tele).
8. Collision / event detection.

## Privacy and secrets

This repo is public. **Never commit** Tailscale IPs or hostnames, passwords, API keys, tokens, or personal data.

- Put your real values in `secrets.properties` (gitignored).
- Copy the template to start: `cp secrets.example.properties secrets.properties`.
- A [gitleaks](https://github.com/gitleaks/gitleaks) check runs on every push and pull request.
- Optional local guard: `pip install pre-commit && pre-commit install`.

Footage stays on the device and your own PC. Nothing is sent to third-party servers.

## License

[Apache-2.0](LICENSE)
