# Driver 9.3: act first, prove after

Written 23 December 2026 from the five "before" runs on the Pixel (build 519) and a full read of the control code.

## What the runs showed

- 37-56% of a run went to Cyclone's own work around the moves, 20-68% to thinking, 3-5% to the moves themselves.
- A turn of the owner's model at the wheel takes about 2 s. Planning first took 17-46 s, and every wake 3-12 s.
- In the run where the model took the wheel, it had the file 85 s later. The crew had tried for four minutes before that.
- Most wakes were false alarms. The step's control was on screen; a small model doubted something beside it.

## Causes and repairs

| # | Seen | Cause | Repair |
|---|---|---|---|
| 1 | Tap on a text box always "rejected by Android" | The box's words are hidden as `<redacted>`, and that placeholder was then used to find the box again | A hidden word is never a search term; the box is found by its id, role and place |
| 2 | 17-46 s before the first move | A whole plan is written first | A Mind run starts at the wheel: the first turn is already a move. Long routine work goes to the crew with `plan_write` |
| 3 | Same hitch raised again and again | Every hitch asks for a new plan, which the same small models doubt again | First hitch: one quick answer that may name the control (`ref`), pressed without asking the small models again. Second hitch without progress: the wheel |
| 4 | "Didn't do what it should", "likely off", "not what the plan expected", "not sure on its own" while all was well | Each small-model answer could stop a move | For a move that can be taken back and whose control is clear, these are notes, not stops. Risk questions still stop |
| 5 | An order fired without reason | One model at 50% was enough | All models that answered must agree and one must be sure |
| 6 | Good pages lost (3 of 5 runs) | "Stuck" pressed Back and reopened the app by itself | The mind takes the wheel instead; Back never closes a page the task just opened |
| 7 | Done, but "couldn't confirm" | One last screen had to prove the whole history | The phone's own log of moves and messages counts as evidence; a second finish after a fresh look needs less |
| 8 | 5-9 looks per move | Toolbox and engine each look after a move | One look is shared |
| 9 | Extra turns to ask for a picture | Boards and viewers have no named parts | A screen that is largely unnamed comes with its picture |
| 10 | Can't hold a photo in a viewer | Only taps could use a point | `tap_point` can hold |
| 11 | Owner's messages waited while the model drove | The wheel didn't receive them | Messages, steers, the time limit, the cost count and the journal all work at the wheel |

## What does not change

Approvals, the vault, private screens, the owner's Stop and Pause, and the rule that anything that sends, pays or deletes
waits for the owner. No app, site or game is named in the code.

## Proof

Unit tests per repair, a replay on the emulator (text box, board under an ad, unnamed viewer), then the same five
runs on the Pixel once the owner allows the build.
