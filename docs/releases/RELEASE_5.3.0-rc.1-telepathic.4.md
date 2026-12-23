# Cyclone 5.3.0-rc.1-telepathic.4 (520)

An owner test build on top of 519. Not signed, not installed, not published.

- **The drawing pad: `phone.draw_path`.** An agent on the PC looks at the screen and gives a line of 2 to 64 places, as shares of the
  screen or of one control, with its speed, a hold first and how it ends. The phone follows it as one finger movement. For maps, sliders,
  carousels, games and carrying something along a route, where a click or a scroll can't say enough.
- **Everything under the line is judged before the finger moves**, a finger wide and from end to end, on the live screen. Deleting,
  paying, sending, granting and signing ask the owner, also when it is an action a list row offers for a sideways swipe. Refused: password
  and code fields, unlock patterns, the keyboard, system bars, cards on top of the app, Cyclone's own screens, money and password apps, the
  screen's edges, and a line that stays on one button.
- **A line is drawn once.** Never repeated by itself. It needs the page the agent looked at: words may have changed since, a control may
  not have moved.
- **The run record keeps the line** (`humanGesture.line`, thousandths of the screen, x and y in turn). A signature and a refused line are
  recorded without their places.
- **A finger that waits now really waits.** Android ends a piece of a movement at its last visible change, so a hold before a line or
  before `phone.drag` was cut short or skipped. Measured on an emulator afterwards: 600 and 1200 ms, as asked.
- **A picture for the agent** (`capture.screenshot` with `forAgent`). Refused for the screens a run record keeps private, for a visible code
  and for a locked phone; looked at before and after the picture. The answer says `checkedForAgent`.

The PC tools offer it for the phone's own screen only: not for background screens or groups of phones. The Mind on the phone doesn't
use it. An app that tells Android nothing about its controls (many games) can't be judged by its words; there only the app, the edges and
the system parts are guarded. A row whose app doesn't announce that a sideways swipe deletes isn't recognised either.

Tried on an emulator over a cable with a test app: a curve, a flick, a slider, a hold, a refused line, and a line over Delete that waited
for the owner's yes. Not tried on a real phone, over Wi-Fi, or in real map and game apps.

Needs a Workbench built after this change. An older Workbench works as before, without the pad.
