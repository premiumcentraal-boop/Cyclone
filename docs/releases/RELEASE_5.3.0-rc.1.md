# Cyclone 5.3.0 RC1 | private Android candidate

**Not published or signed.** Android 13+, package `com.cyclone.mobile`, version code **516**.
The public 5.2.2 RC2 release remains unchanged. This source combines its exact Cyclone Blue visual
changes with the private Android reliability and architecture work.

- **Appearance:** Classic uses the released midnight-blue material and voice levels. A saved Glass
  (Premium) selection is retained; Classic is the default when no preference has been set. Lite keeps
  its restrained rendering policy. The visualizer follows levels, not raw audio.
- **Run controls:** Pause and Stop target the selected run. The card stays at Pausing while an
  admitted operation settles. A working-budget pause can resume the same run; it is not a terminal
  result. Unknown action outcomes are not replayed automatically.
- **Startup:** Optional warming waits until the first usable screen draws. Fresh setup does not
  probe for root; already configured recovery retains its safety gates.
- **Connectivity:** Driver 9.1 and the existing USB route remain. Opt-in encrypted run summaries
  can use a separately owner-approved relay. The distance-pairing preview requires both devices
  to verify and approve; it does not grant remote control. Connection status distinguishes a
  saved pairing, reachability, the last verified receipt and revocation.
- **Structure:** The 51 model tools retain their existing contract. Their definitions and run-history
  responsibilities have clearer owners, without new Gradle modules or shared schema changes.

The Workbench preview is a separate package. Running the local candidate build does not prove a
physical Pixel update, native Windows interoperability or transport reliability. Before distributing
an update, approve the official signing path, verify the released signer lineage and run a real
install-over test from official 5.2.2 RC2. Never substitute a debug or lab signer.
