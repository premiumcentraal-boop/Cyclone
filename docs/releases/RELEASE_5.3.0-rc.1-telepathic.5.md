# Cyclone 5.3.0-rc.1-telepathic.5 (521)

An owner test build on top of 520. Not signed, not installed, not published.

Runs on the Pixel showed Cyclone stopping for things that happen in every kind of app. These are general repairs. Nothing here knows a
benchmark, a game or an app by name, and nothing raises a score only.

- **A page that keeps moving no longer blocks every touch.** A running clock, a live score or a moving ad used to make each tap, swipe and
  zoom "stale". Now the part that is touched must be exactly what was seen, with nothing new over it. The control is still found again on
  the live page, and the approval check still reads the live words. A button that moves or changes its words is still refused.
- **A sideways swipe doesn't press a row by accident.** Android counts a sideways movement that starts and ends on one row as a press. On a
  Settings page such a swipe opened a setting. Now it goes to something that slides, or to a free place; when there is neither, the agent
  is told which row it would have pressed. On a list that changed in between, the words of the row count too, so a mail that took the place
  of another is never swiped away.
- **Zoom is one whole movement**, and two fingers that Android breaks off are lifted. Before, they could stay down and swallow later touches.
- **A swipe is a step of its own** (direction, distance, speed), for carousels, cards, maps and games.
- **A page that doesn't say it scrolls** is scrolled with a thumb in its middle. Not on the home screen, Android's own screens or over the
  keyboard.
- **Something beside the task isn't something in the way.** An ad, a cookie bar or a rating card that doesn't cover the wanted control no
  longer stops the plan.
- **"Any of these will do" is an answer.** For a step that is easy to undo, several good candidates no longer count as doubt.
- **A slow page is no longer a failed step.** Cyclone stopped waiting at the first thing that changed after a tap, also when that was a
  spinner or an empty page. It then called the step missed and asked the big model for a new plan. Now it looks again, for at most 2.5
  seconds, and stops sooner when the page has come to rest. It never taps twice for this. Driver 8.4 did this for menus only; now it goes
  for every step the plan can check.
- **Cyclone's own Back doesn't close what the plan just opened.**
- **A typed request always gets an answer or a run.** It is never silently ignored.

Known limit: on a page that always moves, "something changed" can come from the clock and not from the touch.

The touches were compared with the old code on an emulator. The choices of the small decision models were only tested with made-up
answers. Not tried on a real phone.
