# Cyclone 5.1 · private Android candidate

Package remains com.cyclone.mobile (code 511). Unsigned; not a published release and not installable as an update until signed with the existing compatible release key.

Includes the reviewed Android Alpha 11 sources, the complete green Lite PR #243 (ae79dd4), and the native Settings → PC Gateway redesign. The same native review opens from Home or a system notification. Trust requires a current, unlocked phone decision; a valid fallback QR now also requires an explicit native Allow. Protocol v3.3, the separate fallback wire format and existing paired identities are unchanged. Reopening or declining an offer cannot grant access. No credential appears on Home or in notifications.

The Workbench companion is staged separately. Experimental Driver 5.0 is not included; it remains a separate release decision after acceptance. No Pixel install or update-migration test is implied by these checks.

Driver 4.0 was requested for an opt-in Lab. It is not in this Android runtime: the cited demonstration used a scripted instrumentation actor and test fixture. It had no verified typed checker/finish provider path wired into the production run entry point. Offering an executable setting would mislead testers. The existing user-facing Driving mode, approved Glass and standard Flash/OneMind routes remain from Alpha 11. No 4.0, 5.0 or 5R runtime is enabled or represented by a toggle.
