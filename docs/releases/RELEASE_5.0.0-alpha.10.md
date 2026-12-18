# Cyclone V5 Alpha 10 (Classic overlay, faster)

Android developer update. PC companion and existing release assets are unchanged.

- The overlay from Alpha 5 (Classic) is back as the default on every phone, once. Glass stays one tap away in Settings.
- Over other apps a Classic run shows the full working card (status, progress, steps, Cy). Its arrow folds it into the island with pause and stop; a tap on the island opens the card again. An overlay that is otherwise idle while a run is live shows the same card instead of the ribbon. Every button goes through Task Kit.
- Faster everywhere: opening, folding and the Ask bar to island settle in about 230 ms (was about 320 ms), and the crossfade between surfaces is shorter.
- Glass gets its picture of the app below sooner after it appears, retries when Android says a screenshot came too soon, shrinks the picture on the GPU, and keeps its work off a run's own observations. The picture stays memory only; one made just before the glass leaves is never shown.

Physical Pixel acceptance of this update is not implied by release CI.
