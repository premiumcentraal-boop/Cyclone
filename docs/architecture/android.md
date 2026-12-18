# Android ownership map

Cyclone builds one production phone APK. Organize by responsibility inside its app module; do not
make a Gradle module for each screen or move Android component names just to tidy their paths.

## Find the owner

Paths below are relative to [apps/mobile](../../apps/mobile/).

| Concern | Owns it | First regression to run |
| --- | --- | --- |
| App, permissions and first usable screen | `app/src/main/AndroidManifest.xml`, `MainActivity.kt`, `runtime/safe/`, `permissions/` | `SafeStartupBarrierTest`, `CycloneLiteRenderContractTest`, mobile product guard |
| Ask entry points, overlays, UI | `ui/v32/`, `ui/overlay/`, `mind/modes/AskLedger.kt`; all run buttons through `task/TaskCommands.kt` | `GatewayV5AskAdapterTest`, Task Kit guard |
| Exact run lifetime, budget, recovery | `mind/mission/MindMissions.kt`, `MissionStore.kt` and `RunWorkFence.kt`; `mind/MindLoop.kt` and `mind/one/Conductor.kt` implement engine loops | `RunWorkFenceTest`, `MissionStoreTest`, `MindLoopTest`, `OneMindConductorTest` |
| Tools advertised to a model | `mind/MindToolCatalog.kt`: ordered names, copy and JSON schemas. `PhoneMindToolbox.kt` still owns availability and dispatch | `MindToolCatalogTest`, mission workspace guard |
| Observation, action, verification | `CycloneAccessibilityService.kt`, `PhoneToolExecutor.kt`, `agent/contract/`, `agent/tools/`, `fastpath/` and `runtime/plane/` | Phone truth and tap/gesture boundary tests |
| Run diagnostics and one final result | `ai/AgentTraceRuntime.kt` coordinates run effects and notifications. `AgentTraceStore.kt` owns SQLite migration and the terminal-plus-delivery-intent transaction. `AgentTraceRecords.kt` holds records and `TracePresentation.kt` owns trace copy and scrubbing | `AgentTraceCoreTest`, observation lifecycle and Telepathic completion guards |
| PC connection, protocol and transport | `gateway/`. `GatewayV5AskAdapter.kt` adapts USB requests; `TelepathicWan.kt` and related pairing files project opt-in run summaries. Do not equate a saved pair or a relay reply with a verified Workbench receipt | `GatewayV5AskAdapterTest`, `TelepathicReceiptStatusTest`, existing V5/V33 Workbench contracts |

Kotlin/Java paths in the table start at `app/src/main/java/com/cyclone/mobile/`. Tests mirror the owner
under `app/src/test/java/`. Use the source set, not a filename suffix, to tell if a debug activity
ships: `app/src/debug/` is debug-only, while code in `app/src/main/` needs an actual call-site audit.

## Module and machine boundaries

- `:app` is the package that ships. Its local runtime dependency `:mobilerun-embedded` supplies
  the crashed-process journal, not a second UI or accessibility engine.
- `:test-android-json` provides AOSP's JSON behavior only on the unit-test classpath. Do not ship
  this fixture or substitute a desktop JSON implementation in tests.
- `:connector-client` is the separately distributed AAR. `:connector-sample` is a demo app that
  consumes the client, not part of the production APK.
- `app/src/main/cpp/` is owned by Android. The NDK outputs (`.cxx/`) and APKs are generated,
  not source. `docs/archive/android-tools/` is historical, not a build entry point.
- `apps/device-gateway/` and the browser UI are Workbench/PC-owned. Shared schemas live in
  [protocol/](../../protocol/); version metadata lives in [release/version.toml](../../release/version.toml).
  Coordinate protocol changes with both sides. A working-budget pause keeps the original mission ID,
  remains live on USB, and does not create an internet terminal receipt. Terminal WAN states remain
  2 (complete), 3 (failed), and 4 (stopped). WAN summary sync does not grant phone control.

The critical direction is **surface → exact task command → owning engine → action executor**.
The catalog advertises tools but does not authorize them. The diagnostics store may publish an event
only after its transaction commits; network retry belongs to the gateway, not the database. Root
setup, Android permission prompts, and display ownership are runtime gates, not UI affordances
to move or combine with ordinary startup.

## Validation and release paths

Use the commands in [the mobile README](../../apps/mobile/README.md) and add the nearest unit/contract
tests. [Mobile CI](../../.github/workflows/mobile-ci.yml) and its reusable build verify an unsigned
candidate and exact source metadata. Owner-test signing, if explicitly requested, is a protected
artifact-only path; the separate [V5 publish workflow](../../.github/workflows/v5-publish.yml) is the
public-release path. Historical `android-alpha*` workflows have their own legacy refs. A private
receipt's `publication_authorized` field is not itself a GitHub publisher guard.

Treat an unsigned build, a signed owner test, and a public release as different outcomes. A compiled
manifest and host tests do not establish native Android or Windows behavior.

## Defer rather than churn

- `OpenRouterAdaptiveAgent.kt`, `PhoneMindToolbox.kt` and `MindMissions.kt` are the top candidates
  for further work. Extract one well-tested decision or projection at a time; leave security gates,
  Android callbacks and run lifecycle order intact. Do not rename numbered live code by age alone.
- The Kotlin/AGP/D8 compatibility warnings are a dedicated toolchain change. Fix that separately
  with build and launcher evidence, not by suppressing more lint or swapping dependencies here.
- Native root/non-root behavior, update migration and real Pixel ↔ Workbench pairing/receipt/revoke
  need separate, approved on-device verification.
