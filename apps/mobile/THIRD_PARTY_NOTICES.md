# Third-party notices

## Kyant0 / AndroidLiquidGlass (Backdrop)

Cyclone Mobile uses the Backdrop renderer from [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) and adapts the project's published `LiquidButton`, `InteractiveHighlight`, and `DragGestureInspector` sample code for its shared button layer.

- Upstream source tag used for the integration: `1.0.0`
- Maven artifact: `io.github.kyant0:backdrop:1.0.0`
- Companion capsule artifact used by the upstream sample: `io.github.kyant0:capsule:2.1.1`
- License: Apache License 2.0
- License text: https://www.apache.org/licenses/LICENSE-2.0

The adapted Cyclone source keeps the upstream rendering recipe and attribution comments adjacent to the implementation. Kyant 1.0.0 was selected because its Android LiquidButton implementation has the same core visual recipe used by the later catalog—vibrancy, 2dp blur, 12/24dp lens refraction, interactive deformation, tint and surface-color passes—without requiring Cyclone 4.4.2 to migrate to the later AGP 9 / Compose 1.12 toolchain.

## AndroidX Compose Material Icons

The two Rounded vectors Key and VisibilityOff are from the Android Open Source Project,
`androidx.compose.material:material-icons-extended-android:1.7.8`.
Copyright 2025 The Android Open Source Project. Apache License 2.0.
The local Kotlin files retain the license headers. Only the package and Kotlin visibility
were changed. Other Rounded icons come from Material Icons Core.

[Official source archive](https://dl.google.com/dl/android/maven2/androidx/compose/material/material-icons-extended-android/1.7.8/material-icons-extended-android-1.7.8-sources.jar)
(SHA-256: `77b7e782a519a3e074fc91e09d59334ac1b815edd87d2e89c0c9ca7c95678e93`).
The Apache 2.0 license is bundled at `assets/licenses/cactus-apache-2.0.txt`.
