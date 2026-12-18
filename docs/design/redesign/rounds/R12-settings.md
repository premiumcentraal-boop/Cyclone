# R12: Settings hub and settings pages, glass first (handoff)

Status: **direction agreed by the owner, not built, not phone-verified.** The owner liked the settings hub and sub-page
redesigns and handed the build to another agent. This file is that handoff. It is meant to be enough to build R12
without the canvas.

- Boards (HTML source, open in any browser): [`R12/boards/`](R12/boards/). Each page has `<Page>-Now.dc.html` (Alpha
  4 as the code draws it) and `<Page>-New.dc.html` (the agreed proposal).
- Renders: [`R12/renders/<Page>.jpg`](R12/renders/), with Now on the left and the proposal on the right.
- Material sheet: [`R12/materials.css`](R12/materials.css), the exact CSS the boards use. Rules and samples:
  [`R12/boards/Materials.dc.html`](R12/boards/Materials.dc.html).
- Canvas (private to the owner): https://claude.ai/artifact/RCmwsB8KJHRxNd4QTSV4mS. The main tabs (Home, Ask, Skills,
  Brain, Search) are also on the canvas but are **not** part of this handoff.

## 0. Build on Alpha 4. It is not on `main`.

This is the most likely cause of "it still looks like an older version".

| What | Value |
| --- | --- |
| Release | `v5.0.0-alpha.4` ("Cyclone V5 Alpha 4", prerelease, published 2026-12-10) |
| Commit | `84b309b02a4fc7f1de331d5fe30d8aa428412b17` ("Cyclone V5 Alpha 4 Android: compact navigation and unified model settings") |
| Branch that has it | `release/cyclone-mobile-v5.0.0-alpha.4-android` (and the tag) |
| APK | `Cyclone-5.0.0-alpha.4.apk`, SHA-256 `0fa052b197e978a2552de3a95148ac47974563e9c1fda92205da9d27117a6332` |
| `main` at handoff | `754bfeb9`. It has **diverged** from Alpha 4 (1 ahead, 1 behind) and still carries the Alpha 3 app code. |

On `main`, `CycloneSettings426.kt` still has the separate "Default intelligence" page, the old liquid toggle and the old
autonomy picker. Start from the Alpha 4 commit, or bring it into your branch first. The owner decides how `main` gets
Alpha 4. Check before you write any code:

```bash
git merge-base --is-ancestor 84b309b02a4fc7f1de331d5fe30d8aa428412b17 HEAD && echo "on Alpha 4"
grep -c '"Default intelligence" ->' apps/mobile/app/src/main/java/com/cyclone/mobile/ui/v32/CycloneSettings426.kt  # must be 0
```

Things Alpha 4 changed that the proposal already assumes:
- "Default intelligence" is folded into Model & API. The old id is mapped by `activeSection`.
- Model & API has two cards: "Current model" (`CycloneModelIntelligencePanel`), then "Find and add models"
  (`CycloneOpenRouterCatalog(apiControlsAfterModels = true)`).
- Phone autonomy is a radio list with icons (Security / Tune / Bolt). "Recommended" sits under Independent, with a
  check on the current choice.
- `CycloneLiquidToggle` is now a Material `Switch`. Inside the glass world (`AskGlassScheme`): on = track `#F5F7FA`,
  thumb `#0B0C0F`; off = track `#24272D`, outline `#5E626A`, thumb `#B3B7BF`.

## 1. The direction in one paragraph

Apple glass stays the main material. Every settings page sits on the AskCalm blue field. Content is grouped in
**content glass** (smoked, blurred, with a light top rim), using inset grouped lists in the Apple HIG style. A page may
have **one bright focus card at most**, and only for the thing that matters on that page: a status that is Ready, a
preview, or a primary next step. Text walls go. Each page gets a large title, an optional one-line subtitle, short
rows, and footers under groups for the one sentence that must stay. Copy is real Alpha 4 copy, shortened. No invented
states: values shown on boards (model names, "Balanced", "5 of 8") come from real sources listed below, and anything
that is only a sample is marked as one.

## 2. Materials and how they map to Kotlin

Numbers are dp/sp, taken from `materials.css`. "Exists" means reuse it; "New" means add it next to `AskGlassKit`.

| Name (board CSS) | Spec | Kotlin |
| --- | --- | --- |
| Page field (`.new`) | AskCalm stops `#2B3BF2` 0 · `#1B28C9` .22 · `#111A86` .48 · `#0C1150` .74 · `#090C2B` 1; top glow `#5A6CFF` α.45; side light `#3A1FB8` α.22 | Exists: `AskCalm` |
| Chrome glass (`.chrome`, `.sm`) | smoke black α.58 + top sheen white .10→0 by 45%, blur 26, border white .16, highlight 1.2, shadow y10 r26 black .45 | Exists: `askGlass(..., GlassTier.CHROME)`, `AskRoundChip` (back, search) |
| **ContentGlass** (`.bc`) | radius 24; fill `rgba(6,10,52,.42)` + sheen white .09→.02 (42%)→0; blur 20; border white .15; inner top rim white .30; shadow y12 r28 `rgba(2,4,28,.28)` | **New**. It replaces `V5SettingsGroup` (solid `#101B32`) and `Settings426Surface` on these pages. |
| **FocusCard** (`.hero.focus`) | radius 26; fill white .24→.12; border white .34; inner rim white .55; shadow y16 r36. Padding 22/20/20, gap 16 | **New**. At most one per page. |
| Grouped row (`.br`) | min height 60; padding 10/16; gap 14; title 17; subtitle 13 at white .66; value 15 at white .70; chevron 16 at white .6; divider 1 at white .10, inset 16 (58 with an icon tile) | Adapt `Settings426ListRow` / `AskListRow` |
| Icon tile (`.bt`) | 36, radius 11, white .12. On the hub, tiles take the group colour below | Exists: `AskTile`; colours from `settingsGroupTile()` (defined in Alpha 4 but unused today) |
| Section header (`.bg`) | 15 sp medium, white .78, inset 6 | `Text` |
| Footer (`.bf`) | 13 sp, white .62, inset 16, 8 above | `Text` |
| Large title (`.bt1`) | 34 sp bold, line height 1.1; subtitle (`.bs`) 15 sp, white .76, one line where possible | Replaces `headlineSmall` + `Settings426DetailSubtitle` on these pages |
| Segmented (`.segw`/`.seg`) | tray black .30, radius 24, pad 4; segment height 40; selected = veil white .22 + rim .45 | Adapt `CycloneSettingsReadableChoices` / the liquid segmented selector |
| Primary button (`.pw`) | height 48, capsule, white fill, ink `#1B28C9`, 16 sp medium | **New** (`GlassPrimaryButton`) |
| Secondary button (`.pt`) | height 48, capsule, white .15, border white .22, rim .30 | Exists in spirit: veil capsule |
| Veil round (`.rd`) | 58, white .15, border .20 | Exists: `AskCalm.Veil` / HomeR6 action circles |
| Status dot (`.dot`) | 8; Done `#34C759`, Waiting `#FFB340`, neutral white .5 | Exists: `AskGlass` status colours |
| Switch (`.sw`) | 52×32; on `#34C759` with a white 24 thumb | **Open decision D1** (below) |

Page rhythm: side gutter 20, 26 between blocks, 14 at the top under the back chip, 32 at the bottom. The back
button is the existing 48 chrome round chip.

## 3. The hub (`Settings426Root`)

Board: `Hub-New`. Render: `renders/Hub.jpg`.

1. Top: back chip, then a chrome **search field** ("Search settings") that opens the existing `SettingsIndex` search.
2. **FocusCard: setup progress**, "Setup · 5 of 8". The numbers are the real `"$setupDone/${setupCards.size}"` from
   the Alpha 4 "Set up Cyclone" row; 5 and 8 are sample values. Tapping it opens Set up Cyclone. Hide the card once
   setup is complete. When phone control needs attention, keep Alpha 4's `V5PhoneControlCard` behaviour (it takes
   precedence and Phone control drops out of its group).
3. Groups as content glass. Header names are new; ids and destinations are unchanged:

| Header (new) | Rows (Alpha 4 id → value source) | Tile colour |
| --- | --- | --- |
| Intelligence | Model & API → `modelValue()`; Phone autonomy → `settingsAutonomyLabel`; User notes → On/Off | `#7B61FF` |
| Voice | Live voice → On/Off (see D2); Voice → "OpenRouter" | `#30B85A` |
| Phone | Phone control → dot + `phoneValue()`; Notifications; Background work; Permissions → "3 of 4" from `essentialsReady/4`; Quick setup → "With root" | `#FF9F0A` |
| Look | Visual quality; Working indicator | `#3E7BFA` |
| Your data | Profiles (`Profile engine`); Accounts; App Maps; Vault; Storage. This merges Alpha 4's "Profiles" and "Knowledge" | `#5E5CE6` |
| Connections | PC Gateway; Connectors → "None" / "n on" | `#64D2FF` |
| (no header) | Privacy & safety | `#0A84FF` |
| (no header) | About → `CycloneRelease.label` | `#8E8E93` |

Set up Cyclone moves from the Phone group into the focus card. Keep its search entry.

## 4. Pages

Each row gives the `when (activeSection)` branch in `CycloneSettings426.kt`, or the file that draws the page, and what
the proposal does. **Removed text must go somewhere**: a footer, a row subtitle or an info row. Safety and privacy
sentences are never dropped (§5).

| Page (board) | Alpha 4 source | Proposal |
| --- | --- | --- |
| Model & API (`ModelApi`) | `ModelApi426Card` | FocusCard "Cyclone uses / GPT-5.6 Luna / Fast everyday tasks · text + images", then an **Intelligence** segmented control. The levels come from the provider via `CycloneModelIntelligencePanel`; Low/Medium/High on the board is a sample. Group **Your models**: search field, the selected models as rows (check = in the picker), then "Add models · All of OpenRouter" (opens the catalog). Group **API key**: "OpenRouter key" with a status dot, "Replace key", "Remove key" (danger). Footer: "Kept in Android Keystore. Never shown again." The key is never displayed. |
| Phone autonomy (`Autonomy`) | `"Phone autonomy"` | Radio group of three rows, each with a short subtitle: Ask often "Looks and reads. Asks before it types." · Balanced "Taps and types. Stops before anything that matters." · Independent "All routine controls, including compose and share." with the value "Recommended". Check on the current row. Under it, a content-glass card with a lock veil: "Paying, passwords, deleting and the final send always ask you first." Keep the Alpha 4 icons (Security/Tune/Bolt) as leading tiles. |
| User notes (`Notes`) | `UserNotes426Card` | Row "Use in tasks" with a switch; footer "Only lines that match a task are sent." Group **Your sheet**: three labelled fields, Me / People / Apps (placeholders "Name, city, how you like things done", "Cyclone adds people after runs", "Cyclone adds apps after runs"), then primary "Save". Footer "Cyclone never changes Me." Storage stays the same `# Me / # People / # Apps` markdown; the three fields are views onto its sections. |
| Live voice (`LiveVoice`) | `DriverModeSettings` (`DriveSettings.kt`) | FocusCard: white orb, "Tap the orb to talk", "Hold to move it. Stop is always one tap." **On screen**: Voice button for the car (switch), Button size → "Standard" (opens Smaller/Standard/Larger). **In the car**: Car microphone (switch, "Uses your car kit or headset"), Announce messages (switch), Only from → "Everyone". Footer: "Codes and long messages are never read out. Replies are read back before sending." **Voice**: Voice & recognition → "Fast" (goes to Voice). Row "Safety while driving" opens the Android Auto, stopped-only actions and microphone sentences. Footer: "The microphone opens only when you tap. Nothing is saved." |
| Voice (`Voice`) | `VoiceSettings` (`DriveSettings.kt`) | FocusCard: "Preview" / "Hi, I'm Cyclone." with a white play button, a Fast/Best segmented control, and "Best sounds more natural but starts a little slower." **Listening**: Recognition → OpenRouter, Language → Automatic, End of speech ("How long Cyclone waits after you stop"). **Models**: Speech to text, Understanding, Instant decisions → "Watching"; footer "Instant decisions only watches and compares. It never acts." Secondary "Test voice". |
| Visual quality (`Visual`) | `VISUAL_QUALITY` | Three preview tiles in a radio group (Auto / Full / Lite); the selected tile has a 2 dp white border. Content-glass card with a green dot: "Auto chose Full for this phone." and "If frames slow down, Auto moves to Lite: one shared blur and a calmer rain." (from `VisualQuality.resolved`). |
| Working indicator (`Working`) | `"Working indicator"` | Segmented Trace Field / Edge only / Off. **Style**: 2×2 tiles (Obsidian, Forge, Chameleon, Signal) with a small digit-field preview; footer "Never covers your screen. Battery Saver uses Edge only." Primary "Preview on this screen". **Check**: "Background check · About 10 seconds" with a "Check" button. Tile previews are CSS approximations; draw them with the real Trace Field style colours. |
| Phone control (`PhoneControl`) | `"Phone control"` | FocusCard: green check veil, "Ready", "Cyclone can see and use this phone.", secondary "Accessibility settings". When not ready, show the same card with the repair or setup copy from `HomePhoneControlCopy`. **Make it more reliable**: Notification triggers → Off, Unrestricted battery → Not allowed; footer "Both optional. They help routines run on time." |
| Notifications (`Notify`) | `"Notifications"` | One group: Task results (switch, "A short result when a task finishes"), Notification triggers → Off ("Routines can react to app notifications"). Footer "Triggers need Android notification access. You pick the apps." |
| Background work (`Background`) | `"Background work"` | FocusCard: green veil, "Ready", "Tasks keep running while you use your phone." Then a row "Review setup". When there is a setup failure, show the failure in the card instead. |
| Permissions (`Permissions`) | `Permissions426Card` + `Codes426Card` | Subtitle "All optional. Turn on what you need." **Typing and screen**: Agent Keyboard, Display over apps. **Your info**: Calendar, Contacts; footer "Cyclone reads these. It never changes your contacts." **Timing and voice**: Precise timing, Voice requests, Assistant shortcut. **Codes from texts**: Fill codes from texts (switch), This phone's number → Add; footer "Never for banking or payments. Texts are not saved." Last line: "Screen sharing always asks, every time." Each row shows its real state with a dot and opens the same Android screen as Alpha 4's button. The "Restricted setting" help moves to the row's detail. |
| Profiles (`Profiles`) | `"Profile engine"` → `RootFeaturesCard` | Subtitle "Separate spaces for accounts and app data." Two veil rounds, Add and Manage, then a row "Accounts · Kept in Main, so they survive a deleted profile". |
| Accounts (`Accounts`) | `AccountsSettingsPanel` | Glass search field, segmented All / Main / Not bound / Trash ("Other phones" folds into All, with a caption), then an empty-state card: key veil, "No accounts yet", "Accounts Cyclone creates appear here, bound to their profile." No account data appears on the board. |
| App Maps (`Maps`) | `AppMapsSettingsSection` | Subtitle "How well Cyclone knows each app." Empty-state card: map veil, "No app maps yet", "Map an app once and Cyclone finds its way around faster.", primary "Map an app". Row "Share report". |
| Vault (`Vault`) | `VaultSettingsPanel` | Subtitle "Secrets Cyclone may use, never show." Empty-state card "Nothing saved yet" / "When a task needs a secret, it asks for a slot here." Row "Command Center key → Not on this phone". Slots only: values are never shown. |
| Storage (`Storage`) | `"Storage"` | One group: Routines → Skills, Learned app knowledge → Brain (both open those pages). Footer "Everything stays on this phone." |
| PC Gateway (`Gateway`) | `"PC Gateway"` | FocusCard: PC veil, "Use Cyclone from your PC", "Optional. Your phone works fully without it.", primary "Open PC Gateway". |
| Connectors (`Connectors`) | `Connectors426Card` | Empty-state card: plug veil, "No connector apps", "Apps you install can ask to work with Cyclone. Each one waits for your approval." When there are connectors, list them as grouped rows with their approval state. |
| Privacy & safety (`Privacy`) | `"Privacy & safety"` | Row "Cyclone Safe · Your protected space and recovery". **Always on** (info rows, no chevron): One set of rules, Checked results, Secrets stay out. Then a danger row "Delete data"; footer "You see what will be removed before you confirm." Deletion still goes through the existing review-and-confirm flow. |
| About (`About`) | `"About"` | Centred white app tile, "Cyclone", "V5 Alpha 4", then Version → `5.0.0-alpha.4` and Package → `com.cyclone.mobile` from `CycloneRelease`; never hard-coded. |

Not drawn, so restyle with the same materials: Quick setup (`CycloneQuickSetup`), Set up Cyclone, and the model catalog
screen reached by "Add models".

## 5. Invariants this redesign must keep

- Approval boundaries are unchanged. Paying, passwords, deleting, permissions and the final send still ask. The
  autonomy page and Live voice state this in one line each; do not drop those lines.
- Task buttons keep going through Task Kit (`TaskCommands`); a settings page never calls an engine directly.
- Never show or persist secrets. The API key, vault values, OTPs and text-message contents are never displayed; the
  key field stays write-only.
- Every value on a row comes from the same source Alpha 4 reads. Nothing is filled in to make a page look full.
- `SettingsIndex` search entries and every section id stay valid, so search and deep links still land.
- Accessibility: rows stay ≥ 48 dp targets (60 dp by design); radios use `Role.RadioButton` in a `selectableGroup`;
  switches have labels; headings keep `semantics { heading() }`.

## 6. Open decisions for the owner

- **D1 Switch colour.** The boards use an iOS-style green switch (`#34C759`, Done green). Alpha 4 just moved to the
  standard Material switch (white on, dark thumb). Default if nobody decides: keep the Alpha 4 white switch, since it
  matches the "glass, not colour" rule.
- **D2 Live voice on the hub.** The hub board shows "Live voice button" as an inline switch. That would hide the Live
  voice page. Default: keep a navigation row "Live voice → On/Off" as in Alpha 4.
- **D3 Group names.** The proposal renames Alpha 4's group labels (AI → Intelligence, Appearance → Look, Profiles +
  Knowledge → Your data). Tests that pin group labels need updating if this is kept.

## 7. Done means

- Builds on Alpha 4 (§0 checks pass).
- `cd apps/mobile && ./gradlew :app:testDebugUnitTest` passes. These tests pin settings structure or copy and will
  need deliberate updates, not deletions: `Alpha4SettingsContractTest`, `CycloneAppleUiContractTest`,
  `CycloneVisual42ContractTest`, `V4SettingsPickerLayoutTest`, `V5CobaltVisualContractTest`, `V5SettingsMountTest`,
  `ask/AppR5ContractTest`, `search/SearchR6ContractTest`.
- `python scripts/ci/mobile_product_guard.py` and `python -m pytest scripts/ci/tests/test_mobile_setup_cards.py -q` pass.
- For a distributed build, follow the fast release lane in `AGENTS.md` (bump `versionCode`, release notes).
- Render each page in Full and Lite at 412 × 915 and put it beside `R12/renders/<Page>.jpg`. Say honestly whether it
  was checked on a physical phone.

## Caveats from the design round

- There are no Alpha 4 screenshots in the repo. The "Now" boards were rebuilt from the Alpha 4 code, not captured from
  a phone, so small differences from the real app are possible. The first build step should capture the real Alpha 4
  settings pages on a device or emulator and compare.
- CSS cannot show the real lens, refraction or the shine band; `SmokedGlass.kt` (`AskGlass`) draws those. The boards
  show the intended weight and hierarchy, not the final pixels.
- Sample values on boards: model names, "Balanced", "5 of 8", "3 of 4", intelligence levels. All of them come from
  the sources named above.
