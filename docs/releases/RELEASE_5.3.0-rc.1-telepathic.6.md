# Cyclone 5.3.0-rc.1-telepathic.6 (522), Driver 9.2

An owner test build on top of 521. Not signed, not installed, not published.

Driver 9.2 is what earlier drivers did best (8.3B and 8.4: act on what is seen, prove it once; 9.1: exact swipes and drawn lines) with
the time taken out that was spent on nothing. The times came from two real runs on a Pixel. Nothing here knows a benchmark, a game or
an app by name.

**Faster**

- **A look at a long page.** Of the four seconds a page of 800 items took, half a second was reading. The rest was Cyclone cleaning the
  same words once for every control and copying the whole page for every question. Now that happens once per look.
- **One wait after a touch.** A touch was waited for twice, and the second wait could not see that the page had come. Now there is one
  wait. It ends when the page has changed and stands still, or after one second when it keeps moving. A page that doesn't change still
  gets the full wait.
- **One look after a touch.** What the wait ended on is what the next step reads, as long as Android reported no change since.
- **Pictures for the model.** An exact picture of a page full of photos took one to two seconds to write, and the one for the run record
  went first. Often the model's came too late and was thrown away. The model now gets a quick one; the record keeps exact ones.
- **The first plan.** A model that thinks long used up its whole answer on thinking, and no plan came. It now has room for both, and a
  plan is read however it is laid out. When an answer is cut off, the plan is asked for again briefly.
- **Fewer and shorter thoughts.** An unexpected page doesn't stop a step when the control is clear and the move can be taken back. A
  control and its own frame are one thing. The first hitch gets a quick answer; a second one without progress gets the model's full
  effort, as do the first plan, a changed goal and driving by hand.

**More reliable**

- **Only what lies over the press point is in the way.** Neighbours whose edges touch, what Android paints underneath, and a list's own
  contents no longer refuse a touch. What does cover it still does, and the agent is told what it is.
- **The finish check asks what the goal asks.** An app the goal never named is no longer part of the proof.
- **Buttons called Shopping, Pinterest or pinned are visible again.** The filter for PIN fields hid every name with "pin" in it. PIN
  fields stay hidden, and so does any name with "pin" that isn't on a short list of ordinary words.

- **A setting is never a way around an obstacle.** In a test run Cyclone tried to switch on airplane mode to stop an advert. The model is
  now told to change a setting only when the goal asks for it. This is an instruction, not a lock.

**Logs**

Every run record now also holds: a clock per move and per plan step (pausing, looking, reading, picture, deciding, pressing, settling,
with counts), every model call (effort, time, tokens, cached tokens, thinking tokens, why it stopped), what each decision model said, the
plan answers themselves, why a touch was refused and by what, how each wait ended, and why there was no picture. On a private screen only
the numbers are kept.

Known limits: the first look at a page that just opened still waits for Android. The choice between quick and full thinking was tested with
made-up answers only.

Also new: **several swipes from one decision** (up to five), for photos, carousels and board games. Each one has its own look, checks and
approval, and it stops when another page opens, a swipe doesn't go through or nothing moves further.
