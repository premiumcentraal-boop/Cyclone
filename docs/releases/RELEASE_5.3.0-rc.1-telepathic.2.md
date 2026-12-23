# Cyclone 5.3.0-rc.1-telepathic.2 (518)

An owner test build on top of 517. Not signed, not installed, not published.

- **The two switches are in sight.** "Stay linked over Wi-Fi" and "Keep full run records" are in an open card, "Without the
  cable", on the PC Gateway page. In 517 they were behind the closed section "Connection settings".
- **The link is a part of its own.** `com/cyclone/link` is plain Java and uses nothing of Cyclone's, so another app can copy it.
  Cyclone runs on the same files. What it sends is unchanged: 517 and 518 work with the same Workbench.
- New in that part, and not used by Cyclone: pairing for an app that has none of its own.
- **Sharing the screen leaves the screen alone.** The "Sharing screen" bar and its window are gone. It was in 5.3.0-rc.1 too. Cyclone
  also keeps its own look while sharing; with Glass chosen, the Ask bar used to fall back to the original one. Android's own icon says
  that sharing is on. The notification "Cyclone is sharing your screen" has Stop, and so has PC Gateway. If sharing fails, one short
  message says so.
- **A tap no longer waits for a bar that stands still**, such as the one for storage in use. The phone always answers a PC in time.
- **No action is refused for its number any more.** It was 1 in 32 from a PC, over USB too.
- **Run records keep no picture while it is not known which app is in front.** 517 could keep one of a banking app that was opening.
