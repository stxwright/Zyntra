# ZYNTRA ↔ Ableton Note Parity Matrix

Version 0.1 · 2026-11-28

This is a working product matrix, not a claim that ZYNTRA is feature-identical to Ableton Note.
It compares **app-owned behavior** and calls out platform adaptations, intentional divergences,
and ZYNTRA extras.

## Sources and authority

1. **Current Ableton Note manual** — authoritative for current scope, labels, and limits.
   Referenced by chapter/section number, e.g. `4.2 Clips`, `8.2 MIDI Editor`.
2. **Official Ableton Note introduction video** — authoritative for workflow order and
   interaction affordances. Referenced as `video mm:ss`.
   Source: https://www.youtube.com/watch?v=BjjMEZburmQ
3. **ZYNTRA code and emulator behavior** — authoritative for current implementation state.

Where the video and manual disagree, the manual wins. Known drift is listed at the end.

The manual and video are third-party, copyrighted reference material. This matrix contains our own
summaries and acceptance criteria; it does not reproduce manual text or assets.

## Status legend

| Status | Meaning |
|---|---|
| **Match** | Functionally present and broadly comparable |
| **Partial** | Present but materially incomplete or different in an important way |
| **Missing** | Not implemented |
| **Different** | Implemented with a deliberately different interaction/model |
| **Extra** | ZYNTRA has this; Note is not the comparison target |
| **Out of scope** | Deliberately not pursuing for ZYNTRA’s offline-first Android product |
| **Verify** | Current behavior is unclear and needs an explicit test |

## Priority legend

| Priority | Meaning |
|---|---|
| **P0** | Core Note-like journey is not credible without it |
| **P1** | Important workflow/quality gap |
| **P2** | Polish, advanced workflow, or platform-specific parity |
| **P3** | Optional / long-term / intentionally deferred |

## The P0 end-to-end journey

The matrix should ultimately be judged by this journey:

1. Open Set Library → create Set.
2. Land in Session View with the expected starter tracks.
3. Open Drum Rack, audition, capture a beat, duplicate the clip.
4. Add a melodic part, change preset, use key/scale.
5. Edit notes: select, quantize, transpose/nudge, velocity.
6. Record automation on a sound control.
7. Arrange clips/scenes in Session View; mix.
8. Export audio in the expected scene order.
9. Share or export the Set for further work.

---

## 1. Set Library, Sets, and Global Settings

| ID | Capability | Note reference | ZYNTRA current behavior | Status | Priority | Gap / next action |
|---|---|---|---|---|---|---|
| SL-01 | Set Library with local Sets and demo Sets | 3.2; video 00:09 | Library with local Sets, demo Sets, search, preview, autosave recovery | **Match** | — | Keep; ZYNTRA adds search/preview/autosave |
| SL-02 | New Set opens Session View with three starter tracks: drum, bass, melodic/sampler | 3.1, 4.1, 7.1, 7.4; video 00:21 | New Set creates **four** tracks: Drums, Bass, Synth, Keys; starter effects 1/0/2/1 | **Partial** | **P0** | Reduce to 3 slots (Drum Rack, bass, melodic/sampler); every starter track needs two audio effects per 7.1/7.4. Issue #1 |
| SL-03 | Rename, duplicate, delete Set | 3.3; video 16:42 | Present in Set menu | **Match** | — | Add confirmation/undo policy for delete if missing |
| SL-04 | Change Set artwork | 3.3; video 16:42 | Generative artwork; no artwork picker | **Missing** | **P2** | Add artwork seed/preset picker with persistence |
| SL-05 | Set share/export as portable bundle | 3.3, 10.1; video 16:54 | Project JSON export/import through SAF; no share bundle | **Partial** | **P1** | Define ZYNTRA bundle format and Android share flow; keep JSON compatibility |
| SL-06 | Cloud Set library section | 2.1, 10.1; video 16:07 | No Ableton Cloud; offline-first local library | **Out of scope** | **P3** | Do not copy Ableton Cloud. Consider optional future sync as separate product decision |
| SL-07 | Set search and preview | Not in video | Search, preview playback | **Extra** | — | Retain |
| SL-08 | Autosave recovery | Not in video | Autosave file and recovery banner | **Extra** | — | Retain |
| GS-01 | Dark / high-contrast theme | 2.4.1; video 16:03 | High-contrast toggle | **Match** | — | Verify both themes across all screens |
| GS-02 | Capture timeout behavior | 2.4.2 | Capture timeout and capture mode settings | **Match** | — | Add tests for timeout and fixed/free mode |
| GS-03 | Show pad note/sample names | 2.4.3 | Settings toggles for melodic/drum labels | **Match** | — | Verify on all pad layouts |
| GS-04 | Melodic pad layouts (Fourths, Sequential) | 2.4.4; video 06:16 | Fourths, Sequential, plus Scale Columns | **Match** | — | Keep Scale Columns as extra; add layout acceptance tests |
| GS-05 | Show touches indicator | 2.4.5.1 | Not present | **Missing** | **P3** | Low priority; useful for tutorials/recordings |
| GS-06 | Monitor audio input when headphones connected | 2.4.5.2 | Not present | **Missing** | **P2** | Add only if Android audio routing can do it safely |
| GS-07 | Ableton Link | 2.2.1; video 16:07 | Not present | **Out of scope** | **P3** | Separate integration decision; not required for offline-first core |
| GS-08 | USB and Bluetooth MIDI input | 2.3.1–2.3.2 | USB/BLE MIDI discovery, connect input/output, channel filter | **Match** | — | Add device-removal and reconnect tests |
| GS-09 | Custom MIDI mapping | 2.3.5 | Not present | **Missing** | **P2** | Add mapping model + learn UI; preserve current routing |
| GS-10 | Virtual MIDI network / MIDI from other apps | 2.3.3–2.3.4 | Android MIDI device support; no virtual network | **Partial** | **P2** | Document Android equivalents; add app-to-app MIDI only if platform supports it |
| GS-11 | Help, privacy, review, Live Lite, Discord | 2.5–2.9 | Not present | **Out of scope** | **P3** | Store/business-specific; do not add as product parity |
| GS-12 | Audio engine sample rate/buffer/profile | Not in Note video | Native audio settings and diagnostics | **Extra** | — | Retain; expose only advanced settings |

## 2. Session View

| ID | Capability | Note reference | ZYNTRA current behavior | Status | Priority | Gap / next action |
|---|---|---|---|---|---|---|
| SV-01 | 8 tracks × 8 clips/scenes grid | 4.1–4.3; video 12:49 | 8 tracks, 8 scenes, clip map per track | **Match** | — | Add boundary/interaction tests |
| SV-02 | Track icon opens Instrument View | 4.1; video 00:32 | Track header opens Instrument | **Match** | — | Verify selection state persists |
| SV-03 | Launch/stop clip | 4.2; video 12:54 | Tap clip launches; track stop/stop slot supported | **Match** | — | Add launch/stop state tests |
| SV-04 | Launch/stop quantized to next downbeat | 4.5; video 13:02 | Global quantization Off/1⁄4/1⁄2/1 bar/2/4 bars; default 1 bar | **Different** | **P1** | Decide whether default should be next downbeat; expose musical result clearly |
| SV-05 | Launch scenes as rows | 4.3; video 13:33 | Scene launch column always visible | **Match** | — | Verify scene launch stops other scenes correctly |
| SV-06 | Show/hide scenes | Video 13:33 | Scene column always visible | **Different** | **P2** | Add collapse/show control if space is a real problem |
| SV-07 | Long-press track/clip/scene context menus | 4.5; video 12:23 | Context menus present | **Match** | — | Add all menu actions to automation IDs |
| SV-08 | Drag reorder tracks / move clips between tracks | Video 12:28, 12:37 | Menu move left/right for tracks; no drag; no clip move between tracks | **Missing** | **P1** | Add drag gestures or explicit move-to-track commands; preserve quantization/audio state |
| SV-09 | Add track opens preset browser | Video 14:25 | Add-track dialog selects Drum/Synth/Sampler, then default preset | **Partial** | **P1** | Make add-track flow select a preset before/after creation; random or browsable |
| SV-10 | Mixer mute, solo, volume | 4.4; video 13:11 | Mixer mute/solo/volume, pan, master volume, master FX | **Match** | — | ZYNTRA adds pan/master FX; test against audio engine |
| SV-11 | Create clip by tapping empty slot / Add Clip | 4.2; video 11:34 | Empty slot creates/opens clip and Instrument View; length edited later | **Partial** | **P0** | Add explicit fixed-length clip creation with bar choice; avoid surprising navigation |
| SV-12 | Stop individual track | 4.2; video 12:57 | Stop track clip supported | **Match** | — | Add visible/stop-state test |
| SV-13 | Scene duplicate/delete/reorder | 4.3; video 13:45 | Menu duplicate/delete/move up/down; no drag reorder | **Partial** | **P2** | Add drag reorder or explicit move-to-position |
| SV-14 | Rename tracks, clips, scenes | 4.5 | Present | **Match** | — | Verify names persist and refresh |
| SV-15 | Max 8 tracks and 8 clips per track | 4.1/4.2; video 12:49 | Enforced in ViewModel | **Match** | — | Add limit tests and clear disabled state |
| SV-16 | Track/clip color | Not core video flow | Color cycling menus | **Extra** | — | Retain |

## 3. Set Settings

| ID | Capability | Note reference | ZYNTRA current behavior | Status | Priority | Gap / next action |
|---|---|---|---|---|---|---|
| SS-01 | Metronome | 5.1; video 05:44 | Metronome toggle + engine command | **Match** | — | Test count-in/metronome timing |
| SS-02 | Tempo | 5.2; video 05:49 | BPM 40–240 in tempo dialog; New Set has no tempo prompt and starts at 120 | **Match** | — | Keep persistence/sync tests; first-capture inference covered by IV-13/CN-02 |
| SS-03 | Key & scale | 5.3; video 05:55 | Root note and 12 scale types | **Match** | — | Add scale-aware pad/piano tests |
| SS-04 | Swing and global quantization | Not in video | Swing + quantization controls | **Extra** | — | Retain; document that these are ZYNTRA additions |
| SS-05 | Export Audio disabled when Set is empty | 5.4 | Export dialog opens regardless; export may fail/produce empty render | **Partial** | **P2** | Disable/annotate export when no clips; show clear empty-state reason |

## 4. Instrument View and Performance

| ID | Capability | Note reference | ZYNTRA current behavior | Status | Priority | Gap / next action |
|---|---|---|---|---|---|---|
| IV-01 | Drum Rack 4×4 pads | 6; video 00:37 | 4×4 pad grid, multi-touch, velocity by Y position | **Match** | — | Add pad press/hold/release tests |
| IV-02 | Drum Rack control pages | 7.2.2; video 00:39 | Five tabs: Pads, Sample, Pad FX, Kit FX, Seq | **Different** | **P2** | Keep Seq as extra; decide whether four-page mode is needed for parity |
| IV-03 | Melodic Instrument View: controls, clip, note grid | 6.1; video 06:05 | Controls/clip strip/pads; responsive layout | **Partial** | **P1** | Compare section proportions and access to clip/MIDI editor |
| IV-04 | Open Sidebar for performance options | 6.1; video 02:02 | No sidebar; Note Repeat/layout/octave controls inline | **Missing** | **P2** | Add compact expandable panel if controls become crowded |
| IV-05 | Note Repeat with time division | 8.1.3; video 02:07 | Note Repeat rates and engine interval | **Match** | — | Test hold behavior and rate changes during playback |
| IV-06 | Single Pad mode with varying velocity | Video 02:17 | Pitch mode (16P) exists; no Single Pad performance mode | **Missing** | **P1** | Add single-pad mode with XY velocity and selected pad routing |
| IV-07 | Change octave | Video 06:20 | Octave down/up and label | **Match** | — | Test boundaries and pad labels |
| IV-08 | Keys layout | Video 06:16 | Pad layouts; Scale Columns is keyboard-like but not a piano keyboard | **Partial** | **P1** | Add a true keys layout or justify Scale Columns as the Android equivalent |
| IV-09 | Preset header / browser | 7.1.1; video 00:57 | Per-device synth presets, drum kit presets, sample browser; no unified track-preset browser | **Partial** | **P1** | Add unified track preset browser and selected-preset state |
| IV-10 | User presets | 7.1.2 | No save-user-preset flow | **Missing** | **P1** | Add preset naming/save/delete with project compatibility |
| IV-11 | Clip preview / “No Clip” state | 6.1; video 00:45 | Clip preview strip and empty state | **Match** | — | Verify empty, populated, playing states |
| IV-12 | Capture, clear, overdub, duplicate, add | 8.1; video 01:19–02:29 | Capture, clear capture, overdub, duplicate clip | **Partial** | **P1** | Clarify/implement “Add” staging semantics and capture-state UI |
| IV-13 | First captured clip sets tempo/loop | Video 01:45 | First stopped-transport capture infers BPM and loop length; notes are rescaled to the inferred tempo | **Match** | — | Keep conservative fallback for sparse/rubato input; add automation acceptance flow |
| IV-14 | Drum pad parameters | 7.2.2; video 02:46 | Volume, pitch, pan, decay, tone, send, start/end, mute, reverse, choke, color, rename | **Match** | — | Add parameter persistence tests |
| IV-15 | Drum sample controls | 7.2.2/7.3; video 02:57 | Start/end, pitch, decay, tone, send; waveform display; mic recording | **Partial** | **P1** | Add transient auto-crop, waveform drag, gain gesture, pinch zoom, sample swap affordance |
| IV-16 | Swap/browse samples | 7.3; video 03:52 | Sample browser, assign, built-in/user samples | **Match** | — | Verify recorded samples appear in browser |
| IV-17 | Pad Effects as send/return | 7.4; video 04:13 | Per-pad effect chain, send amount, effect presets | **Partial** | **P1** | Compare send/return model; add effect preset selection consistency |
| IV-18 | Kit Effects | 7.4; video 04:40 | Track-level effects with presets | **Partial** | **P1** | Verify kit-wide effect scope and preset switching |
| IV-19 | Step sequencer | Not in video/manual comparison | Seq tab with step sequencing | **Extra** | — | Retain as differentiation; keep out of parity score |
| IV-20 | Instrument effects | 7.4; video 10:52 | Up to 8 track effect slots, 12 DSP types | **Different** | **P2** | ZYNTRA exceeds Note here; do not regress to 2 effects |
| IV-21 | Drift and Wavetable devices | 7.2.1, 7.2.4 | Subtractive synth and sampler; no Drift/Wavetable device models | **Different** | **P2** | Decide whether sound parity requires equivalent devices or only comparable sound design |
| IV-22 | Built-in sound library | 7.1 | Built-in synth presets, kits, generated samples | **Partial** | **P2** | Build ZYNTRA-owned library; do not copy Ableton presets or samples |
| IV-23 | Track presets saved by user | 7.1.2 | Missing | **Missing** | **P1** | Same as IV-10; resolve once |
| IV-24 | Parameter automation menu | 7.5.1; video 10:23 | Automation recording and lane display; no per-parameter mute/delete/fixed-line menu | **Missing** | **P1** | Add parameter automation context menu and fixed-value line |
| IV-25 | Automation recording indicator | 7.5; video 10:04 | Recording mode/lanes exist; no per-control automation dot | **Partial** | **P1** | Add indicator per automated parameter and dotted-line preview |

## 5. Capturing and MIDI Editing

| ID | Capability | Note reference | ZYNTRA current behavior | Status | Priority | Gap / next action |
|---|---|---|---|---|---|---|
| CN-01 | Fixed-length and free-length capture | 8.1.1–8.1.2 | Capture mode settings and fixed bars; detection for free length | **Partial** | **P0** | Put mode/length choice in the capture flow, not only global settings |
| CN-02 | Capture tempo from first performance | Video 01:45 | First capture can set BPM and loop; later captures keep the existing BPM | **Match** | — | Add regression coverage for existing-clip captures and weak input |
| CN-03 | Overdub into existing clip | 8.1; video 01:51 | Overdub merge with timing alignment | **Match** | — | Add regression tests for overlapping notes |
| CN-04 | Duplicate clip | Video 01:54 | Duplicate to next empty scene | **Match** | — | Add destination/full-grid behavior |
| CN-05 | Expand/collapse MIDI editor | 8.2; video 06:50 | Full-screen piano-roll route; back navigation | **Partial** | **P2** | Add embedded/expandable editor state if Note-like flow matters |
| CN-06 | Draw/select/erase notes | 8.2; video 07:02 | Draw/select/erase tools | **Match** | — | Add tool-state tests |
| CN-07 | Move/resize notes | 8.2; video 07:09 | Drag move, right-edge resize | **Match** | — | Test snapping and bounds |
| CN-08 | Bar selection, delete, duplicate, crop | 8.2; video 07:02–09:16 | Loop duplicate/crop/clear commands; no bar-level selection/duplication | **Partial** | **P1** | Add bar selection/marquee and bar-level operations |
| CN-09 | Quantize notes | 8.2; video 07:16 | Quantize with strength and grid | **Match** | — | Test grid/triplet behavior |
| CN-10 | Note menu operations | 8.2; video 07:23–08:24 | No Note menu; separate toolbar commands | **Missing** | **P1** | Add Operations/Quantize/Velocity menu, especially transpose |
| CN-11 | Nudge notes by time division | 8.2; video 08:12 | Nudge left/right by grid | **Match** | — | Add scale-aware nudge tests |
| CN-12 | Delete selected notes | 8.2; video 08:24 | Delete selected notes | **Match** | — | Add confirmation/undo test |
| CN-13 | Undo/redo | 8.2; video 08:29 | Undo/redo stacks in ViewModel | **Match** | — | Test across clip and mixer edits |
| CN-14 | Velocity editing | 8.2; video 08:51 | Velocity lane and selected-note slider | **Match** | — | Test multi-note selection |
| CN-15 | Two-finger velocity ramp | 8.2; video 08:58 | Missing | **Missing** | **P2** | Add gesture or explicit velocity ramp command |
| CN-16 | Loop brace and clip length | 8.2 | Loop start/end, lengths 1–16 bars, loop toggle | **Match** | — | Test loop edits after resize/crop |
| CN-17 | Triplet grid | 8.2; video 07:23 | 1/8T and 1/16T grid options | **Match** | — | Add quantize/note tests |
| CN-18 | Show/clear automation in editor | 7.5; video 10:04 | Automation lane preview and clear | **Partial** | **P1** | Add edit/delete by lane, not only clear all |
| CN-19 | Per-parameter automation settings | 7.5.1; video 10:23 | Missing mute/delete/fixed-line menu | **Missing** | **P1** | Implement parameter-level automation model and menu |
| CN-20 | Scale-aware transpose | 8.2; video 08:07 | No transpose command; key/scale affects playback | **Missing** | **P1** | Add diatonic and chromatic transpose operations |
| CN-21 | Fullscreen/landscape editor | 8.2 | Responsive Compose layout; no dedicated landscape editor state | **Partial** | **P2** | Add explicit fullscreen/landscape behavior if required |

## 6. Export, Sharing, and Interoperability

| ID | Capability | Note reference | ZYNTRA current behavior | Status | Priority | Gap / next action |
|---|---|---|---|---|---|---|
| EX-01 | WAV audio export | 10.2; video 15:37 | WAV export to Downloads, 16/24/32-bit, 44.1/48 kHz | **Match** | — | Add render correctness tests |
| EX-02 | M4A export | 10.2; video 15:37 | Not present | **Missing** | **P2** | Add AAC/M4A export if product needs it |
| EX-03 | Scene-order render, longest clip per scene | 10.2; video 15:44 | Full-set export is a timeline render; no evidence of scene concatenation | **Missing / Verify** | **P0** | Verify current full-set behavior; implement scene-ordered render or document difference |
| EX-04 | Export full Set / scene / track | 10.2 | Scope modes full set, scene, track | **Extra** | — | Retain; align full-set semantics with EX-03 |
| EX-05 | Share portable Set bundle | 10.1; video 16:54 | JSON project export/import; no share sheet/bundle | **Partial** | **P1** | Define bundle format and Android share intent; keep JSON import/export |
| EX-06 | Ableton Cloud upload | 10.1; video 16:14 | Not present | **Out of scope** | **P3** | Deliberate offline-first decision; revisit only with a cloud product plan |
| EX-07 | Live interoperability | 10.1; video 17:22 | No Live/Cloud interop; JSON/MIDI export | **Out of scope** | **P3** | Do not claim Live compatibility without a real conversion path |
| EX-08 | Sample import from other apps | 9; video 14:52 | Android ACTION_SEND/VIEW audio, SAF import, mic recording | **Match** | — | Test share intents and file-type coverage |
| EX-09 | MIDI file export | Not in video | Standard MIDI export | **Extra** | — | Retain; add SMF correctness tests |
| EX-10 | Project JSON export/import | Not in video | `.notecraft.json` export/import | **Extra** | — | Retain for offline portability |

## 7. Platform, Accessibility, and Automation

| ID | Capability | Note reference | ZYNTRA current behavior | Status | Priority | Gap / next action |
|---|---|---|---|---|---|---|
| PA-01 | iOS Share/AirDrop equivalents | Video 14:52, 16:57 | Android share intents and SAF pickers | **Different** | — | Treat as platform adaptation, not a parity failure |
| PA-02 | iOS-only import/export conventions | Video | Android documents/content URIs | **Different** | — | Document Android equivalents |
| PA-03 | Semantic automation and stable control IDs | Not in Note | Versioned debug RPC, semantics inspection, actions, batches, coverage CLI | **Extra** | — | Keep as ZYNTRA differentiator |
| PA-04 | Screenshot fallback for canvas visuals | Not in Note | Explicit screenshot action | **Extra** | — | Keep; use only for genuinely visual details |
| PA-05 | Accessibility labels/roles for custom controls | General accessibility | Knobs, pads, chips, scroll containers now have authored IDs/semantics | **Partial** | **P1** | Add remaining content descriptions and run accessibility scans |
| PA-06 | Cloud/account/business integrations | 2.5–2.9, 10.1 | Not present | **Out of scope** | **P3** | Keep out of scope unless product strategy changes |

---

## Summary

<!-- parity-summary:start -->
| Status | Rows |
|---|---:|
| **Match** | 40 |
| **Partial** | 23 |
| **Missing** | 15 |
| **Different** | 7 |
| **Extra** | 11 |
| **Out of scope** | 6 |
| **Missing / Verify** | 1 |
| **Verify** | 0 |
| **Total** | 103 |

Priority: **4 P0**, **23 P1**, **16 P2**, **7 P3**, 51 retained/extra rows without a parity priority.

| Area | Rows |
|---|---:|
| Set Library/Global | 8 |
| Global Settings | 12 |
| Session View | 16 |
| Set Settings | 5 |
| Instrument/Performance | 25 |
| Capture/MIDI Editing | 21 |
| Export/Sharing | 10 |
| Platform/Accessibility | 6 |
<!-- parity-summary:end -->

## Immediate recommended backlog

### P0 — core parity blockers

1. **SL-02** — new Sets should start with three slots (Drum Rack, bass, melodic/sampler),
   each carrying two audio effects, matching Note’s starter layout. Issue #1.
2. **SV-11 / CN-01** — make clip creation/capture flow match Note:
   explicit fixed/free length and clear staging/Add semantics.
3. **EX-03** — verify and fix full-Set export so it matches the intended scene-order render model.

### P1 — major workflow gaps

1. **SV-08** — drag reorder tracks and move clips between tracks.
2. **SV-09 / IV-09 / IV-10** — unified preset browser, add-track preset flow, user presets.
3. **IV-06 / IV-08** — Single Pad mode and true keys layout.
4. **IV-15 / IV-17 / IV-18** — sample edit gestures, transient crop, pad send/return and kit effects.
5. **CN-08 / CN-10 / CN-19 / CN-20** — bar operations, Note menu, automation settings,
   scale-aware transpose.
6. **EX-05** — portable Set bundle/share flow.

### P2 — polish and platform depth

- Set artwork, show/hide scenes, show touches, monitor input, MIDI mapping, M4A, embedded MIDI
  editor, velocity ramp, landscape/fullscreen editing, Drift/Wavetable equivalents.

### Out of scope unless strategy changes

- Ableton Cloud, Ableton Link, Live Cloud/Live format interoperability, Ableton account/review/
  Live Lite/Discord, and copying Ableton artwork, presets, samples, or branding.

## Known source drift

| Topic | Video | Current manual | Matrix action |
|---|---|---|---|
| Cloud Set limit | Five | Up to eight | Manual wins |
| Drum Rack pages | Four | Compare current manual | ZYNTRA has five tabs incl. Seq; treat as different/extra |
| Platform | iOS | Current manual | Android adaptations are intentional |
| Export formats | WAV/M4A | Current manual | ZYNTRA has WAV + MIDI/JSON; M4A is a gap |
| Live version | 11.2+ | Current manual | Historical context only |
| Starter track roles | Shows three tracks and opens on a Drum Rack | 4.1 sets three default tracks; 3.1 lists drum/bass/melodic/Sampler presets; 7.1 calls each Track Preset random | Treat drum → bass → melodic/sampler as observed slot categories; randomize the preset within each slot |

## How to use this matrix

- Keep statuses evidence-based. If a row says **Verify**, add a test or emulator recording before
  changing the status.
- Do not mark a workflow **Match** merely because a control exists; mark it **Match** only when the
  user outcome and important edge cases are comparable.
- Keep manual and video references as links/anchors and summaries, not copied text.
- Re-run the automation `coverage` command after UI changes; the goal is no un-authored
  actionable controls on primary screens.
- Do not use Ableton trademarks, artwork, presets, samples, or copy in ZYNTRA branding.
