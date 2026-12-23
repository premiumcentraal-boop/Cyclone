# Cyclone 5.3.0-rc.1-telepathic.7 (523), Driver 9.3

Act first, prove after. Built on 522 (Driver 9.2). The reasons and the measurements are in `docs/DRIVER_9_3_PLAN.md`.

## What changes for a run

- **It moves in its first turn.** A Mind run no longer writes a whole plan before it touches the phone. The owner's model acts
  itself and hands long routine work to the crew. Short (Flash) runs plan as before.
- **Text boxes with something in them can be tapped, held and typed into.** Their words are hidden for privacy; the
  placeholder was used to look the box up again, so no such tap could ever work, in any app.
- **Between controls that carry the same words, the one that was chosen is pressed.**
- **One look per move.** The look an action ends with is also the look the next decision uses.
- **A page with a large part without names comes with its picture**, in the same look, so no turn goes to asking for one.
- **A point of the picture can be held**, for menus on pictures and items without a name.
- **Small models advise.** For a press that can be taken back, a doubt about something beside the step no longer stops it.
  Two controls that both fit still do, and so do risk, login, permission and payment questions.
- **A stuck crew gives the wheel back** instead of pressing Back or reopening the app.
- **A finish is judged on the phone's own log of the run** as well as on the last screen.
- **At the wheel the owner is heard**: messages, a changed task, the working time limit, the cost and the journal.
- **A changed task gets its own proof**; the done check of the old one is dropped.

## Looking and moving

- **A look waits until the page has arrived.** A page read while it slid in led to a refused next action.
- **Back is never confused with a page that was still loading.**
- **A swipe stays in the area it was meant for**, and Cyclone sees from the picture whether anything moved there.
- **A press on a page that moved on gets one second try** on a fresh look. Typing, Back, points and drags never repeat.
- **No fixed wait and no second reading after each move.** On the emulator a checked swipe went from about 1.3 s to 0.9 s.
- **Rows are named by their title**, not by their small print. Saved names in the old order keep working.
- **The model hears the real reason** when something can't be done, such as "this list is at its end".

## Logs

New in the run record: `finish/check` (what code said, what the done question said, how often it was doubted), `advice` and
`move` lines in the run's events, `shared` looks, `press` (a control that was gone just before the press) and `circles`. Every step
also says how long aiming, the finger, waiting, looking and noting took, and `stale` says why an action was not admitted.

## Known limits

- A run driven at the wheel leaves no recipe, so doing the same task again starts at the wheel too.
- Tested on an emulator and by unit tests; the Pixel runs still have to show what it brings.
