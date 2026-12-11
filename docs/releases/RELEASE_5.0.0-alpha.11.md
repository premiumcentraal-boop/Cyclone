# Cyclone V5 Alpha 11 (Quality presets)

Android developer update. PC companion and existing release assets are unchanged.

- Visual quality has three presets plus Auto: Premium (the full look: tilt light, breathing dots, Glass bending a live picture of the app below, full Trace Field), Standard (the same look without the always-on effects) and Lite (as before). A stored "Full" choice reads as Premium.
- Auto picks by the phone: Premium on phones Android rates as recent high-end (such as Pixel 8), Lite on budget phones, Standard in between. Slow frames step it down one preset at a time.
- The overlay follows the phone's load from Android's own signals: warm lowers one preset, hot goes to Lite, Battery Saver keeps Auto at Standard or lower; it comes back when the phone cools. Nothing polls.
- While a run is live, the overlay checks itself every 2 s and puts the working card back if Android took its window away.

Physical Pixel acceptance of this update is not implied by release CI.
