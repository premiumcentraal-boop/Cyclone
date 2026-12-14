# Cyclone 5.2.0: Android

This Android build is part of the coordinated 5.2 release. It uses the official `com.cyclone.mobile` package, version code **512**, and keeps Android 13 and later support across the same four processor architectures. The Workbench has a separate source and build; its verification does not come from this document.

- **Smaller APK.** Only the two extended icon vectors the app displays are included, and design-preview tooling is restricted to debug builds. In a controlled, same-test-key comparison the universal APK was 21.33 MiB smaller than 5.1 RC1. That measures the APK file, not installed storage or a general speed improvement.
- **More reliable Ask visuals.** Pausing or replacing a scene no longer lets an old video start after pause. Slow scene decoding is handled away from the screen thread, and a replacement waits for the previous decoder to stop. Lite keeps its static backgrounds; Glass, run progress and pause/resume remain available in their existing modes.
- **Less repeated work.** The app avoids repeating a successful initial inventory scan on the first resume, avoids warming visuals that Lite will not display, and reuses drawing objects for selected overlays. The performance study did not establish faster cold or warm launch times.
- **Compatibility.** PC Gateway keeps its existing pairing flow and protocol. There are no new permissions, model-routing changes, account migrations, or experimental autonomous Driver modes in this update.

For an officially signed installation of 5.1 RC1 (511), open the signed 5.2 APK and choose **Update**, rather than uninstalling the old app. A real-device in-place upgrade must be reported separately; the source review and Android CI are not a physical Pixel acceptance run.
