# Cyclone 5.2

**Stronger, better, faster.**

[**Download Android APK**](https://github.com/premiumcentraal-boop/Cyclone/releases/download/v5.2.0/Cyclone-5.2.0.apk) · [**Download Windows Workbench**](https://github.com/premiumcentraal-boop/Cyclone/releases/download/v5.2.0/Cyclone-Workbench-5.2.0-CMD1-Windows-x64.zip) · [**Release notes**](https://github.com/premiumcentraal-boop/Cyclone/releases/tag/v5.2.0) · [Architecture](docs/ARCHITECTURE.md)

Cyclone brings Android automation, connected phones, and AI-assisted work into one workspace. Ask on your phone, follow work in Workbench, and step in when needed.

![Cyclone V4 versus V5 horse meme](docs/design/v5-launch/horse.jpg)

## What’s new in 5.2

- **Smaller Android APK:** 46.7 MB, down 32.4% from the official 5.1 RC1 download.
- **More reliable Ask Cyclone playback:** fixed the decoder stall and prevented playback from restarting after pause. Lite and Glass are still available on Android.
- **Workbench for Windows:** Home’s Action Queue opens the exact approval or run, Find jumps to related work, and Runs, Pages, and Workspaces keep activity and project material together. This edition works locally.

## The Improvement Lab

![Cyclone Improvement Lab research, build, run and verify loop](docs/design/v5-launch/lab.jpg)

**We work on Cyclone every day. We ship changes when they earn their place.**

The Lab is designed to research failures, build candidates, run matched experiments and verify outcomes independently. Reliability comes first, then quality, speed and measured cost. Experiments run beside the app; the released baseline does not absorb every experiment automatically. Native paired benchmarks and continuous-operation validation are still in progress.

## Install

- **Android 13 or later:** open the signed APK on your phone. On compatible official Cyclone builds, install over the existing app; do not uninstall first.
- **Windows x64:** extract the unsigned portable Workbench ZIP to a fresh folder, open `Workbench Shell.cmd`, then type `cyclone` to start or `cyclone stop` to stop. Chrome or Edge is required. The portable update channel is not enabled yet. See the [release notes](https://github.com/premiumcentraal-boop/Cyclone/releases/tag/v5.2.0) for details.

## Verification

[Android 5.2 CI](https://github.com/premiumcentraal-boop/Cyclone/actions/runs/49190581153) built and signed the APK and ran 3,105 passing tests. The Workbench package passed Windows x64 startup, repeat launch, and stop checks. After release, the exact signed APK upgraded official 5.1 RC1 on an Android 15 emulator without uninstalling and retained setup. Physical phone validation remains separate.

## Development

```text
apps/mobile/          Android product and execution engine
apps/device-gateway/  PC gateway and Glass hosting
apps/glass/           Browser dashboard
tools/                Constrained MCP adapters, connector SDK and testbench
scripts/ci/            Product and version guards
packaging/pc/          Optional web-only companion packaging
release/version.toml   Authoritative product identity
```

Android build requirements: JDK 17 and Android SDK 35.

```bash
cd apps/mobile
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

Read [AGENTS.md](AGENTS.md) and [architecture](docs/ARCHITECTURE.md) before changing runtime boundaries. Historic versions remain in Git history and [Releases](https://github.com/premiumcentraal-boop/Cyclone/releases).

## License

Proprietary. Third-party components remain under their respective licenses; see [open-source components](docs/OPEN_SOURCE_COMPONENTS.md).
