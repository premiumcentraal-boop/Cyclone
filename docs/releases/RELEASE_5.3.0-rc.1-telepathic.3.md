# Cyclone 5.3.0-rc.1-telepathic.3 (519)

An owner test build on top of 518. Not signed, not installed, not published.

- **An agent scrolls the area it names.** `phone.scroll` read the area only from a nested `selector`; the `elementId` a PC agent sends
  beside the direction was ignored, and the first area on the page was used.
- **A page with an area inside another one scrolls.** On Settings, "About phone", the outer area can only go back up. The list inside it
  now moves. Without a name Cyclone takes the outermost area that can move that way, upright before sideways. The result says which area
  it was (`humanGesture.scrollArea`). How the finger moves is unchanged.
- **Scrolling goes on when something on the page ticks.** "About phone" shows a running clock, so the page was never quite the one the
  agent had read and every scroll was refused. A scroll now only needs the current observation, the same app and the same surface. Every
  other action still needs the exact page.
- **The end of a list is said plainly** and the screen is not touched. Before, a finger swiped anyway; at the home screen that opened the
  notifications.
- **The PC can act again after Cyclone restarts.** After an update, a reboot or low memory the link came back by itself, but every action
  was refused until someone opened Cyclone. The first action now loads the same rules; if that fails, actions stay refused.
- **Disconnect lasts.** "Disconnect session" on the PC Gateway page ended a session the PC opened again within seconds. "Disconnect" turns
  PC Gateway off: no cable, no Wi-Fi, until the owner turns it on again. The pair stays.

Works with the same Workbench as 517 and 518. A Workbench built after this change also says "Turned off on the phone" (within about 20
seconds) and comes back by itself; an older one with the cable in may need Connect once.

Tried on an emulator over USB: scrolling with no name, the outer and the inner area, both ways and at both ends; Disconnect and on again;
acting after an update without opening Cyclone. Not yet tried on the Pixel or over Wi-Fi.
