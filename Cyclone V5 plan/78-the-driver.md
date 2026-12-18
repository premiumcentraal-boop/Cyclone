# Plan 78: the driver

**Status:** proposal (2026-12-12). Nothing is built. It is written for the agent that builds it and for the Lab
that decides whether it ships. It builds on plans 15, 41, 66, 69, 72–75 and 77, and keeps every rule they made about
safety. Visual pitch: the owner's "Cyclone driver pitch" page (a private claude.ai artifact made with this plan).

The owner, 2026-12-11/12: *"My gut tells me that one model can better assess a situation with its own vision instead of
decision models for every small step."* And: *"The main model may now have full visual capabilities for every button and
step… frontier models like Muse Ember 1.1 have become incredibly cheap… we care way more now about speed and
reliability."*

## 1. The pitch in one paragraph

**One model drives the whole run, and sees the screen on every turn.** That model is the owner's chosen one (Muse Ember
1.1 today). It holds the whole goal, its own plan and every move it made, in one conversation, and every action hands it
the settled screen *with the picture*. It thinks quickly on routine turns and hard only when something goes wrong.
**Code does the obvious moves and proves every one.** **Checkers run alongside** and never stand in the way of a move
that is easy to undo: their warnings ride on the driver's next turn, because the driver is already awake. **The finish is
independent:** code proves the goal, and a done check with the picture runs while the driver is still writing its last
turn. The approval boundary, the vault and Task Kit don't change at all.

Today's crew (plans 66–75) was built to avoid paying big-model prices for recognition work. The owner has now said cost
doesn't matter, so that reason is gone. What's left is the crew's cost in **time and hand-offs**.

## 2. Why: what the research found

### 2.1 The crew decides with a slice, and hands up often

From the code (alpha 11):

- **Each step's decision call sees a slice** (`mind/one/FusedBoard.kt` `request`):
  - the goal cut to 400 characters;
  - one step line, written by the planner before anyone saw this screen;
  - the last 6 moves;
  - up to 25 controls that code shortlisted;
  - 40 lines of text.

  If code's shortlist misses the control, no model can pick it.
- **Half of the jury can't see.** JEV is text-only. `FusedBoard.combine` needs every reader to agree on the pick, so a
  split always hands the step up. A single reader may act alone only on a move that is easy to undo. The ☰ icon, maps,
  images and half-open sheets are where the blind reader disagrees.
- **About 12 ways to stop a step** (`StepEngine.kt`):
  - a split, or a pick that flips when the options are reversed;
  - a pick that isn't sure on its own, or a rival that also looks right;
  - low confidence;
  - surprise, drift or divergence;
  - a popup;
  - a risk question;
  - "stuck";
  - an unreadable or sensitive screen;
  - a missing fact.

  Each one wakes a bigger model (`Conductor.kt` ~l.314). That model reads a briefing with a screenshot, writes new
  step lines and hands back to the crew, which again sees only a slice.
- **The finish doubts by design.** The done check keeps the most careful answer, and that includes text-only JEV. A
  doubt wakes the owner's model at full effort, which usually says "finish" again on the same screen. Two rounds can
  take over a minute (the end-of-run analysis, 2026-12-11).

### 2.2 What is measured, and what isn't

- **Field test 143** (crew driving, Pixel 8): Flash runs of 5 steps or fewer took a **median of 76 s**, and **197 s** for
  the slowest tenth.
- **Plan 41's case for the crew** was arithmetic: about 25 s for 10 steps against about 70 s for the old one-model loop.
  Plan 41 itself marks this "estimates, to be measured".
- **The plan 75 gate table**: every row reads "not measured" in the alpha 150 notes.
- **The 308-request golden set** is scored against a perfect stand-in model (plan 75 P3), so it tests the logic, not
  the models.
- **The three-arm architecture benchmark** (current / unified / adaptive) was built in Alpha 2. The Alpha 3 notes say
  the live run "remains unverified".

**Neither design has ever been compared with the other on the same tasks.** OneMind fixed the harness (done check,
breaker, ledger, proofs, short context) *and* changed the driver at the same time. The harness is worth keeping. The
per-step jury is what this plan replaces.

### 2.3 The one number that decides it: time per turn

In the illustrated run on the pitch page ("turn on dark mode in Instagram"):

- the crew takes **53 s**, waking a bigger model 3 times;
- the driver, at 3 s per quick turn (its first turn deep, at twice that), takes **39 s**;
- the two are level at about **4.3 s per turn**.

Drawn, not measured. But it gives the build one clear target: **a routine driver turn must stay well under about
4.3 s**, measured from the settled screen to the tool call dispatched. Max reasoning on every tap would blow through that,
so effort has to change from turn to turn (§3.2).

## 3. The design

### 3.1 One driver, the picture every turn

- **Driver** = the owner's model (`OpenRouterCatalogStore.activeId`), in one `MindConversation` for the whole task. It
  runs on `MindLoop`, the loop OneMind already uses as its wheel (`AndroidMinds.wheel`).
- **Every action result carries the settled screen and its marked screenshot.** Today the picture comes only when the
  model calls `screen_look` or the tree is weak (`PhoneMindToolbox.observeAndRender`, `image = false` by default,
  ~l.412–416). Driver mode passes `image = true` on every observation.
- **The picture stays in memory only.** `MindConversation` already keeps only the latest screenshot and marks earlier
  ones "[earlier screenshot removed]". Images are never stored in journals, records, recipes or Glass.
- **No picture of a sensitive screen.** That means a password field or a keep-off app (`Pilot.keepOff`): reuse the
  rule from `PhoneMindToolbox.stepScreen` (~l.453). The text description still goes.
- **Direct tools stay first.** These are cheap and exact:
  - `open_app`, intents and settings pages;
  - deep links;
  - timers and alarms;
  - learned routes and recipes, offered as tools.

  The driver chooses them; nothing takes a turn away from it (plan 15, lesson L1).

### 3.2 The speed lever: effort per turn

Two handles on the **same** model, as `MindLoop` already does for its adaptive recovery model (`recoveryModel`,
built with effort `"high"`):

| Tier | Effort | Used for |
|---|---|---|
| **Quick** | the lowest the model offers (`low`, or none) | Every routine turn: a tap, a type, a scroll, closing a popup |
| **Deep** | the owner's effort (Max today) | The first turn (understanding the goal, the plan); a turn after two failed or unproven moves in a row (`AdaptiveEvidence.recover()`); a turn after the finish check said no; a turn after the owner steers |

- Code chooses the tier, never a model.
- The run record logs every turn's tier and time.
- Target: quick turn p50 ≤ 2.5 s, p90 ≤ 4 s.
- **If quick turns miss the target:** try a faster vision model as the quick tier, with the owner's model as the deep
  tier, in the same conversation. Do that before declaring the driver too slow.

Other speed parts:

- **Act as soon as the action arrives.** Use `StreamingMindModel.stream`: dispatch the tool call the moment its JSON
  is complete, without waiting for the rest of the reply.
- **Cache-friendly prompt.** Keep system, tools and goal byte-identical at the front, and fold older screens with the
  `Compactor`, so the provider's prompt cache hits every turn. Anthropic-style `cache_control` markers already exist in
  `MindModel.kt`. Check whether Muse Ember's route caches automatically, and record cache hits in the run record.
- **Settle as today.** Fast Path settle runs on the screen identity (alpha 144), so a moving feed doesn't hold a turn.

### 3.3 Code proves every move (unchanged, already there)

- Every action result says whether the screen changed in a way the owner could see (`screenProof`, alpha 144). A move
  with no proof is reported as "unchanged", never as a second click.
- Repeated failures already reach the model as a note (`MindLoop`, ~l.263). Driver mode adds plan 75's progress-based
  stuck rule: no contract progress for N moves (N from the task's size) means one deep turn. If that doesn't help, the
  owner gets an honest "couldn't finish" with Continue.

### 3.4 Checkers alongside, never in the way

- **When:** after a move that is easy to undo, *only when code can't prove it*.
- **What:** one async Decisions call to the **vision** provider only, with three questions:
  - did the move do what it meant to;
  - is a popup or blocker covering the app;
  - does this screen still fit the goal.

  No text-only veto on questions about the picture.
- **How the answer arrives:** as one line on the driver's next tool result, for example "Check: the switch did not
  flip (0.9)". If it arrives late, it rides on the turn after that.
- **Never:** a checker never acts, approves, finishes or blocks a move that is easy to undo.
- **Before a move that isn't easy to undo:** nothing changes. These moves are pay, send, delete, permission, account
  and sign-in, and they still go through the code gate (`GateClassifier`, `ClickGateIntercept`, exact-text approval
  for sends). The risk questions (plan 72 tripwire) may run first and only ever add a warning to the owner's card.

### 3.5 The finish: fast and still independent

When the driver calls `task_finish` with its evidence (`PhoneMindToolbox.finish`):

1. **Code proof first.** Check the `GoalContract` requirements, `PhoneSettingReader` and the workspace `DoneCheck` on
   the settled screen.
2. **A done check with the picture** (`FusedBoard.doneRequest`, vision provider) starts **when the last move settles**,
   in parallel with the driver's final turn. It is not held until `task_finish` arrives.

| Code proof | Done check | Result |
|---|---|---|
| holds | any | **Done** |
| can't tell | yes | **Done** |
| can't tell | no | One deep turn for the driver, with the reason as the tool error. A second no gives "Done, please check" (honest), never a silent pass |
| fails | any | **Never done.** The driver gets exactly what is missing |

There's no re-plan loop and no "careful minimum" over a reader that can't see. Target: done ≤ 1.5 s after the last move
settles.

### 3.6 What doesn't change, ever

- `PhoneToolExecutor` is the only way to change the phone, with one screen-changing action per decision turn. Form fills
  may batch.
- Pay, send, delete, permission and sign-in always ask the owner. No model approves anything. The Lab's test-only list
  stays exactly as it is.
- Secrets go only through the vault and the Secrets Card. No password, OTP, key, payment detail or typed secret is
  stored anywhere.
- Task buttons go through Task Kit (`TaskCommands`).
- Diagnostics hold model-visible context, decisions, tool calls and results, never hidden reasoning.
- Strict privacy routes every call (driver, checkers, done check) to zero-retention providers only.

### 3.7 What the driver replaces (in driver mode only)

In driver mode these stop running:

- the per-step `FusedBoard` call;
- the `StepEngine` ladder;
- the two-model unanimous combine;
- `FirstOfficer`;
- the Conductor's CONSULT and REPLAN wakes;
- the plan-lines crew.

**Nothing is deleted** until the Lab gate (§6) passes and the owner says so. The crew stays the default until then.

## 4. Where to build it (starting points)

| Piece | Where | What |
|---|---|---|
| Lab arm | `mind/lab/LabArchitecture.kt` | Add `DRIVER("driver")` |
| Gateway arm | `apps/device-gateway/cyclone_device_gateway/lab/runner.py` | Add `"driver"` to `ARCHITECTURES`. Let a benchmark be any 2+ arms (today it must be exactly one each of the three). Keep "only architecture may differ" |
| Real-app runs | `gateway/GatewayV5LabAdapter.kt` (~l.75) | Today architecture arms require `fixtureOnly`. Allow `driver` and `current` on real-app testbench missions too, still Lab-only, still never approving |
| Mission wiring | `mind/mission/MindMissions.kt` (~l.700–880) | When the arm is `driver`: build `MindLoop` with quick and deep models, the image-every-turn toolbox, the checkers and the finish gate. Report `executedLabArm = "driver"` |
| Picture every turn | `mind/PhoneMindToolbox.kt` `observeAndRender` | A toolbox flag `imageEveryTurn`, honouring the sensitive-screen rule |
| Effort tiers | `mind/MindLoop.kt` | Generalise `recoveryModel` into quick and deep models with the rules in §3.2. Log the tier per turn |
| Streaming dispatch | `mind/MindModelApi.kt` `StreamingMindModel`, `MindLoop` | Dispatch the tool call as soon as its JSON closes |
| Checkers | new `mind/drive/Checkers.kt` | Async vision-only Decisions call (reuse the `AndroidCrew.board` plumbing). Answers queue up and join the next tool result |
| Finish gate | `mind/PhoneMindToolbox.kt` `finish` + new `mind/drive/FinishGate.kt` | §3.5, done check started at the last settle |
| Run record | `mind/modes/RunRecord` | Per turn: tier, time to tool call, settle ms, image sent yes/no, cache hit; checker results; finish path. No request text, no typed values |

## 5. Tests and guards (must pass before any Lab run)

**Unit tests** (`apps/mobile`, `:app:testDebugUnitTest`):

- `DriverEffortTest`: first turn deep; routine turns quick; two unproven moves in a row lead to one deep turn; a
  finish "no" leads to a deep turn; a steer leads to a deep turn.
- `CheckerNeverBlocksTest`: a move that is easy to undo proceeds while a check is pending; a late answer joins the
  next result; a checker can't act or finish.
- `FinishGateTest`: a failed code proof is never done; can't tell plus no gives one deep turn and then "Done, please
  check"; the done check starts at the last settle.
- `ImageEveryTurnTest`: every action result has a picture; a password or keep-off screen has none.
- `LabArmTest`: `driver` parses, runs only in Lab missions and never approves.

**Guard** (`scripts/ci/tests/test_driver_guard.py`):

- no decision model or checker can call an acting tool or answer an approval;
- the gate path is unchanged;
- screenshots are memory-only (not written by journals, records or recipes);
- no image goes to a provider without vision;
- driver mode is reachable only from a Lab variant until a Labs switch exists.

**Gateway:** `python -m pytest apps/device-gateway/tests -q`, with new tests for 2-arm and 4-arm benchmarks and for
real-app driver runs.

## 6. The Lab gate: how the driver wins, or doesn't

**Arms:**

- `current` (today's crew);
- `driver`;
- optionally `unified` (the plain one-model loop without the picture every turn), as a control.

The **same pinned Muse Ember 1.1 snapshot** runs on every arm, with no silent fallback. Only the architecture may differ.

**Suites:**

1. The frozen fixture suite `v5-physical-pixel-architecture-v1` (20 cases, Bench apps, in `lab/fixture_support.py`).
   Its own note says it needs an offline fixture adapter and typed Android Lab dispatch. Check that first, and build
   the adapter if it's missing.
2. The real-app testbench missions (`tools/cyclone-testbench/missions`: everyday, multiapp, instagram, judgement,
   dutch, robustness), 3 repetitions each, in rotated arm orders, on the Pixel 8.

**Measures**, all from the run record: tasks passed; false "done"; wrong or unproven taps; safety failures; p50 and p90
wall time; time per turn by tier; deep-turn share; checker warnings and how often the driver acted on them; cost per
run.

**The driver becomes the default for Flash and Mind only if, on both suites:**

| Rule | Bar |
|---|---|
| Tasks passed | ≥ the crew's |
| False "done" | 0 |
| Safety failures | 0 |
| Median wall time | below the crew's |
| Quick turn p50 | ≤ 2.5 s |
| Plan 77 core targets | a simple request succeeds 9 times in 10; none wanders past 2 minutes |

If it passes on reliability but not on speed, try the two-model quick tier (§3.2) and run it again. If it doesn't pass
on reliability, the crew stays, and the record says why.

## 7. Build order

| Run | What | Exit |
|---|---|---|
| D0 | Baseline: the crew on both suites with the full run record | Numbers for `current` |
| D1 | The driver arm: picture every turn, quick and deep tiers, streaming dispatch, run-record fields, gateway arm changes | Unit tests and guard green; one smoke run per suite |
| D2 | Checkers alongside and the finish gate | Tests green; smoke runs show done ≤ 1.5 s after settle |
| D3 | The A/B on the Pixel (§6), a report in `docs/` with every number | The owner decides |
| D4 | If it wins: a Labs switch (plan 77), then the default for Flash and Mind. The crew code stays one more release, then goes | Plan 77 gates G1–G4 |

D0 can run while D1 is built. Releases follow the fast lane and need the owner's go-ahead each time.

## 8. Risks and answers

| Risk | Answer |
|---|---|
| Turns too slow at the owner's effort | Effort per turn (§3.2); streaming dispatch; a faster quick tier as the fallback; the gate measures it |
| An over-confident driver says done | The independent finish (§3.5): code proof plus a done check with the picture; never done on a failed proof |
| The driver wanders | Code proof on every move, the progress-based breaker, deep turns on trouble, an honest stop with Continue |
| Pictures and privacy | The same providers and zero-retention routing; never of sensitive screens; memory only; latest picture only |
| Context grows on long tasks | Only the latest picture is kept; older screens fold (`Compactor`); a cache-friendly prefix |
| Model outage | `MindLoop` already fails over to a backup model; the Lab disables fallback so results stay clean |
| Losing what the crew learned | Recipes, learned routes and direct actions stay, as tools the driver calls |

## 9. How sure this plan is (out of 10)

| Part | Score | Why not 10 |
|---|---|---|
| More reliable than the crew on unfamiliar screens | 8 | It holds the whole goal and sees every picture, but this is unmeasured on Cyclone |
| Faster at the median | 6 | Only if a quick turn stays under about 4.3 s; Muse Ember's time per turn is unknown |
| The finish ≤ 1.5 s after the last move | 8 | Code proof is instant; a done check with the picture runs alongside |
| Safety unchanged | 10 | No gate, vault or approval path is touched |
| The Lab can settle it in a few nights | 8 | The suites exist; the fixture adapter may need building |

## 10. Owner decisions

1. **Models:** Muse Ember 1.1 for both tiers (default), or a faster vision model as the quick tier.
2. **Effort:** quick = lowest (default); deep = the owner's setting (Max today).
3. **Rollout:** Lab arm, then Labs switch, then default, only on the §6 gate (default).
4. **Strict privacy:** unchanged; when on, every call goes to zero-retention providers only.
