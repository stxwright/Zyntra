# ZYNTRA semantic automation

ZYNTRA now has an app-side semantic interaction layer for LLM/emulator control. It is deliberately
small and uses the application's existing architecture:

- **Compose** owns the rendered UI and the semantics tree.
- **`StudioViewModel` / repositories** own project, clip, MIDI, instrument, effect and export
  operations.
- **`AudioEngineController` / JNI / C++ Oboe** continue to own audio and real-time processing.
- **`AutomationRuntime`** is a Kotlin coordinator. It reads Compose semantics, invokes real
  semantics actions, and calls existing ViewModel entry points. It never touches native audio
  state directly.
- The external controller talks to a **debug-only `ContentProvider`** via Binder. There is no
  HTTP/Rust/cloud service.

> The repository does **not** contain an LLM agent or emulator controller. The provider is the
> integration seam for an external controller. No end-to-end LLM integration is claimed.

## Build and run

```bash
export ANDROID_HOME=/path/to/android-sdk
export JAVA_HOME=/path/to/jdk21
gradle :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.aistudio.notecraft.k7m4x2/com.example.MainActivity
```

The provider exists only in debug builds:

```
content://com.aistudio.notecraft.k7m4x2.automation
```

Convenience CLI (standard library only):

```bash
python3 tools/automation/zyntra_automation.py status
python3 tools/automation/zyntra_automation.py inspect
python3 tools/automation/zyntra_automation.py inspect --no-elements
python3 tools/automation/zyntra_automation.py execute --actions-file actions.json
python3 tools/automation/zyntra_automation.py screenshot --format jpeg
python3 tools/automation/zyntra_automation.py coverage
python3 tools/automation/zyntra_automation.py measure
```

Raw invocation:

```bash
adb shell content call \
  --uri content://com.aistudio.notecraft.k7m4x2.automation \
  --method rpc \
  --arg '{"version":1,"requestId":"r1","method":"inspect","inspect":{"maxElements":40}}'
```

When driving a Windows emulator from WSL, point the CLI at the Windows ADB binary and serial:

```bash
export ADB=/mnt/c/Users/<you>/AppData/Local/Android/Sdk/platform-tools/adb.exe
export ZYNTRA_SERIAL=emulator-5556
export ZYNTRA_INLINE=1
python3 tools/automation/zyntra_automation.py status
```

`ZYNTRA_INLINE=1` reads the provider's inline JSON response instead of relying on
host/guest filesystem path translation. `--timeout-ms` can extend long requests such as export.

The Bundle contains `ok`, `summary`, `revision`, `screen`, and `path`. `path` points to the full
JSON response in the app's external files directory. Large responses/screenshots are intentionally
not forced through the Binder transaction limit.

## Protocol

All requests and responses are versioned JSON (`version: 1`). Unknown fields are ignored for
forward compatibility.

### Request

```json
{
  "version": 1,
  "requestId": "workflow-42",
  "method": "execute",
  "timeoutMs": 20000,
  "idempotencyKey": "create-save-42",
  "inspect": {"includeElements": true, "includeNotes": true, "maxElements": 60},
  "execute": {
    "actions": [],
    "stopOnFailure": true,
    "includeState": false
  },
  "screenshot": {"format": "jpeg", "maxWidth": 720, "quality": 80}
}
```

Methods: `status`, `inspect`, `execute`, `screenshot`.

### Actions

Every UI action can carry `expectedScreen` and/or `expectedRevision`. If either does not match,
the action fails with `stale_screen` / `stale_target` before any UI mutation.

```json
{"type":"tap","id":"project.create","longPress":false}
{"type":"tap","id":"project.delete.abc123","confirm":true}
{"type":"setText","id":"project.name","text":"Night Drive","submit":false}
{"type":"setProgress","id":"knob_filter_cutoff","value":0.7}
{"type":"scroll","id":"optional.container","direction":"down","amount":0.8}
{"type":"scrollTo","id":"project.item.abc","direction":"down","maxSteps":10}
{"type":"scrollToIndex","id":"project.list","index":8}
{"type":"press","id":"instrument.pad.2_2"}
{"type":"release","id":"instrument.pad.2_2"}
{"type":"hold","id":"drum.pad.0","durationMs":250}
{"type":"custom","id":"knob_filter_cutoff","label":"Reset"}
{"type":"back"}
{"type":"waitFor","condition":{"type":"screenIs","screen":"session"},"timeoutMs":5000}
{"type":"screenshot","format":"jpeg","maxWidth":720}
{"type":"domain","operation":{"type":"project.create","name":"Night Drive","bpm":124}}
{"type":"domain","operation":{"type":"track.add","trackType":"synth"}}
```

Conditions include `screenIs`, `elementExists`, `elementAbsent`, `elementEnabled`,
`elementSelected`, `projectExists`, `transportPlaying`, `selectedTrack`, `selectedClip`,
`activeClip`, `selectedPianoNote`, `exportComplete`, `loadingComplete`, `revisionChanged`.

### Domain operations

Domain actions call existing `StudioViewModel` methods, so validation, undo, autosave and native
engine synchronization remain unchanged.

- Projects: `project.create`, `project.open`, `project.save`, `project.bpm`, `project.exportWav`
- Tracks/mixer: `track.add`, `track.select`, `track.volume`, `track.pan`, `track.mute`,
  `track.solo`, `track.openInstrument`
- Scenes/clips: `scene.select`, `scene.launch`, `clip.select`, `clip.launch`,
  `clip.openPianoRoll`
- Piano roll: `piano.note.select`, `piano.note.create`, `piano.note.update`,
  `piano.note.delete`
- Sound design: `instrument.synthParam`, `instrument.samplerParam`, `effect.setBypassed`,
  `effect.setParam`

`piano.note.delete` requires `confirm: true` **and** a request-level `idempotencyKey`.
`project.exportWav` requires an `idempotencyKey` so retries cannot silently create duplicate files.
A repeated request with the same key returns the cached response (`replayed: true`) for two
minutes.

### Response

```json
{
  "version": 1,
  "requestId": "workflow-42",
  "method": "execute",
  "ok": true,
  "summary": "2/2 actions ok; screen=session; revision=91",
  "durationMs": 412,
  "screen": "session",
  "revision": 91,
  "state": {
    "screen": "session",
    "revision": 91,
    "project": {"id":"...", "name":"Night Drive", "bpm":124.0},
    "selection": {"trackIndex":0, "sceneIndex":0},
    "transport": {"isPlaying":false},
    "loading": {"isExporting":false}
  },
  "results": [
    {"index":0,"action":"domain:project.create","ok":true,"durationMs":285,"stateChanged":true}
  ],
  "halted": false,
  "remainingActions": 0
}
```

Compact state is always returned. `elements` are included for `inspect`, or after failures,
navigation changes, and explicit `includeState: true`. Unchanged screens are not repeatedly
returned.

## Stable IDs

IDs are authored with a custom Compose semantics key, preserving existing `testTag`s. Examples:

| Area | IDs |
|---|---|
| Library | `project.create`, `project.name`, `project.create.confirm`, `project.item.<projectId>`, `project.open.<projectId>`, `project.preview.<projectId>` |
| Session | `session.menu`, `project.save`, `project.export`, `transport.play` / `transport.stop`, `transport.restart`, `track.add`, `track.open.<trackId>`, `clip.slot.<trackId>.<scene>`, `scene.launch.<scene>` |
| Piano roll | `piano.grid.canvas`, `piano.tool.draw`, `piano.note.deleteSelected`, `piano.quantize`, `piano.undo`, `piano.redo`, transport IDs |
| Instruments | `instrument.tab.device`, `instrument.tab.fx1`, `instrument.pad.<row>_<column>`, `instrument.capture`, `effect.slot.<slot>`, `effect.bypass`, `effect.param.<slot>.<index>` |
| Mixer/export | `track.mute.<trackId>`, `track.solo.<trackId>`, `master.volume`, `export.wav`, `export.cancel` |

Some ids are dynamic (`transport.play` vs `transport.stop`) so the next action is explicit.
Untagged nodes receive derived `auto:...` ids with `stable: false`; the LLM should prefer authored
ids. Run `python3 tools/automation/zyntra_automation.py coverage` on a screen to see stable/derived
counts, derived IDs, and duplicate IDs. Authored-ID expansion currently reports zero derived and
zero duplicate IDs on all primary screens and the export dialog.

`setProgress` values are in the target control's Compose range. Knobs use normalized `0..1`;
standard sliders use their own value range.

## Inspection and revision semantics

`inspect` reads the **merged Compose semantics tree** from the activity window and from Compose
dialog/popup windows. When the NavHost still has the outgoing screen composed during a transition,
only the active `screen.<name>` subtree is returned. `uiReady=false` means the incoming screen root
is not composed yet; wait for it instead of acting. The list is capped (`maxElements`, default 60,
hard max 120), and decorative text/tooltip wrappers are filtered out. It includes:

- current screen and project/editor context
- session tracks/scenes and active/queued clips
- selection and piano-roll note list (bounded to 512)
- loading/export/resampling/status state
- enabled, selected, checked, value, available actions
- a monotonically increasing revision

The revision changes when screen, project data, selection, transport, elements, or piano notes
change. It is used for stale-target detection and to decide whether a batch must stop and
re-inspect.

## Reliability rules

- Requests are serialized with a `Mutex`; concurrent requests get `busy`.
- Batch max is 32 actions; screenshot max is 4 per request; waits are bounded.
- `scrollTo` advances the largest scrollable container up to `maxSteps` (default 10) and then
  reports `element_not_found`; increase it for long lazy lists.
- Batch stops on the first failure by default.
- After an unexpected screen change, the batch stops unless the next action is a wait,
  screenshot, back, or explicitly expects the new screen.
- UI actions never use coordinates. `tap`/`setText`/`scroll`/`setProgress`/`scrollToIndex`
  invoke Compose semantics actions. `press`/`release`/`hold` invoke named custom accessibility
  actions exposed by performance pads and keys.
- Knobs publish slider-style `progressBarRangeInfo`/`setProgress` semantics plus a `Reset`
  custom action. Pads publish `tap` plus `Press`/`Release`, so note length and pad hold can be
  automated without coordinates.
- The root sets `testTagsAsResourceId = true`, so existing Compose test tags are also visible as
  Android resource IDs to UiAutomator/Appium. The authored `automationId` remains the preferred
  API identifier.
- Destructive UI targets (`project.delete.*`, `track.menu.delete.*`, `clip.menu.delete.*`,
  `scene.menu.clear.*`, `effect.*.remove`, piano delete/clear) require `confirm: true` and a
  request-level `idempotencyKey`. Deleting through the UI is never silently confirmed.
- Inspection of a modal dialog/menu exposes only that topmost window, so background controls
  cannot be tapped through it.
- Screenshots are explicit only and are written to the app external files directory.
- System permission dialogs remain under Android's normal permission flow and are not automated.
- Piano-roll notes use a screen-provided session because the notes are Canvas-drawn; the session
  calls the same `onUpdateClip`/selection code as the pointer handlers.

## Measured results

**Important:** ZYNTRA has no LLM/emulator controller in the repository. These are **app-side
measurements**, not end-to-end LLM performance. LLM latency, token accounting, and screenshot
inspection time are excluded. The "low-level UI" number is a comparator built with the new layer
(inspect → tap → inspect → setText → tap/wait → save → inspect), not a pre-change baseline.
Both paths use the existing domain save for the final save step; the comparison isolates the
project-creation choreography, which is where the redundant inspection/tap calls occur.

Environment (actual run):

- Android 35 AOSP ATD emulator (`zyntra_atd`), x86_64, headless, 2 GB RAM
- Debug APK from this branch, JDK 21, Gradle 9.8.0
- 4 steady-state runs of `python3 tools/automation/zyntra_automation.py measure`
  (an initial cold run had one extra onboarding-dismiss call and is excluded)

| Workflow | RPC calls | Screenshots | Response bytes | Elapsed |
|---|---:|---:|---:|---:|
| Low-level UI (dialog flow) | 6 | 0 | 46,656–56,288 | 6.17–6.74 s |
| Batched domain (create + wait + save, then inspect) | 2 | 0 | 27,954–27,961 | 2.07–2.09 s |

Mean app-side reduction: **66.7% fewer calls**, **44.7% fewer response bytes**, **67.2% less
wall time** (6.33 s → 2.08 s). Explicit screenshot measurement: 720×1600 JPEG, 60,456 bytes, 55 ms
in one sample. No screenshots were needed in either measured workflow.

Verification also covered, on the same emulator:

- project create via dialog (`tap`, `setText`, `tap`, `waitFor`) and save
- batched project create/save with idempotent replay
- open project → piano roll, select/create/update/delete a piano note
- set a track effect parameter and a synth cutoff parameter
- WAV export to Downloads with `waitFor exportComplete`
- explicit screenshot capture and pull
- stale-revision rejection (`stale_target`) before a tap
- `setProgress`/`custom Reset` on a synth knob, `scrollToIndex` on the project list,
  `press`/`release`/`hold` on drum and melodic pads
- `coverage` reported **0 derived IDs and 0 duplicate IDs** on library, session, drum rack,
  synth, piano roll, sample browser, settings, and the export dialog after authored-ID expansion
- four automation provider instrumentation tests (plus the existing example test), and the full
  unit-test suite

## Limitations

- No external LLM/emulator controller is present in this repository, so end-to-end LLM call,
  screenshot and wall-clock measurements cannot be reported.
- Dialog/popup windows are discovered through the platform `WindowManagerGlobal.mViews` list. This
  worked on the Android 35 emulator; if a future Android release restricts that reflection, the
  main window remains inspectable but dialog/popup elements may be omitted. The domain operations
  above are the reliable alternative for those workflows.
- The provider is debug-only. Release builds have no external automation surface.
- Canvas-only visual details (waveform appearance, exact note geometry, visual alignment) still
  require a screenshot; semantics cannot represent them.
- UI Automator/accessibility can still see Compose text, but coordinate taps are not used by this
  layer.
- Android system file pickers / permission dialogs are intentionally not bypassed. Export to
  Downloads is supported without SAF; export to an arbitrary folder still requires the picker.
