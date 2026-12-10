# 1.0.0-rc.3 evidence
Results: `docs/evidence/v1.0.0-rc.3/`. Build 1.0.0.202612101633, DBeaver CE 26.2.4, Linux aarch64, Xvfb. Single runs.

| Check | Result |
| --- | --- |
| Unit tests | 36/36 |
| Panel, real mouse and keyboard (`tools/it/lifecycle.sh panel`) | rc.3 9/9; rc.2 3/9 |
| Same with SQL Ghost Text 3.3.0, first-run window closed (build before rc.3, same code) | 9/9 |
| Install from Portable ZIP: main, restart, corrupt | 0 failures |
| Install from Portable ZIP: visual | 3 colour failures, also on rc.2 (#21) |
| Install from Standard ZIP: main | 0 failures |
| Standard ZIP with SQL Ghost Text: gate | 0 failures |
| Standard ZIP with SQL Ghost Text: main | 3 failures (inline rename ×2, hover), identical on rc.2; cause not established |

Not reproduced: the reported freeze and wrong-folder deletion (#18).

# Test and performance evidence (1.0.0-beta.1)

## Environment
- Real DBeaver CE 26.2.4 (Linux aarch64 tarball), OpenJDK 64-bit, Xvfb + openbox, disposable Docker container with `--network none`.
- Host: Apple M3 Pro (Mac15,6), Docker Desktop VM: 11 CPUs, 12 GB RAM; DBeaver `-Xmx3g`.
- Scripts are synthetic; connection "IT Postgres (unreachable)" points at `db.invalid` so any database call would fail loudly. Tests assert nothing connected.

## Results (raw logs in `docs/evidence/`)
| Suite | Result |
|---|---|
| Unit tests (pure-Java model, store, search) | 35/35 pass |
| Integration, main phase (in DBeaver) | 18/18 pass |
| Integration, restart phase (state restored after DBeaver restart) | 5/5 pass |
| Integration, corrupt-state phase (garbage state file, recovered from backup) | 1/1 pass |
| Bench phase 10 / 100 / 500 editors | runs complete; see below |

Main phase covers: folders (nesting, counters, virtual), undo, cycle rejection, rename of a dirty script (new name immediately, unsaved text, caret, undo availability and connection preserved, file renamed on save), rename of a clean script (caret, content, connection kept), inline rename Enter/Escape, validator, alias for non-file editor, hover preview of unsaved text without activation or connection, search over collapsed folders / unsaved text / folder names, restoring expansion state, rapid open/close, content assist still working.

## Performance (ms; p50 / p95)
Targets: activation p95 < 20, tree update p95 < 50, search p95 < 100, hover render p95 < 100.

| Editors | Activation | Tree update | Search | Hover render |
|---|---|---|---|---|
| 10 | 0.16 / 0.34 | 5.0 / 6.7 | 1.7 / 3.9 | 15.3 / 25.5 (8 samples) |
| 100 | 0.25 / 0.43 | 3.6 / 6.0 | 9.1 / 21.0 | 11.9 / 24.3 (21 samples) |
| 500 | 15.6 / **19.6** | 14.8 / 29.3 | 57.2 / **106.1** | 15.4 / 38.1 (21 samples) |

At 500 editors search p95 (106 ms) misses the 100 ms target and activation p95 (19.6 ms) is just under 20 ms with a p50 of 15 ms that does not scale linearly; both are tracked as issues. Opening 500 editors takes ~190 s in DBeaver itself (not this plug-in). Memory: heap after closing all editors 54 / 119 / 370 MB (10 / 100 / 500); listener and node counts return to zero. Sample counts are small (30-300), so p95 is indicative only. Single machine, single run per size.

## Not verified
Windows and native macOS or native Linux x86_64 runs; a real mouse-driven drag-and-drop test (model-level moves and the DnD validation logic are covered, the SWT gesture is not); dark theme rendering; SQL Ghost Text compatibility run; DBeaver versions other than 26.2.4; hover Escape while the view is maximized (see issues).


---

# beta.3 stabilization evidence (1.0.0-beta.3)
Same environment as above (DBeaver CE 26.2.4, Linux aarch64, Xvfb, `--network none`). Raw logs and screenshots: `docs/evidence/beta3/` (before/after shots in `docs/evidence/beta3/` and `docs/evidence/beta3/before/`; the "before" run is a beta.2 build driven by the same harness, whose assertions for the new behavior failed as expected).

## Results
| Suite | Result |
|---|---|
| Unit tests | 35/35 |
| Integration main / restart / corrupt | all pass (0 failures) |
| Integration `visual` (new) | 0 failures: native-vs-vertical color parity (light, dark; unselected and active), hover geometry (short 242x83, long 442x203 px, outside list, one popup, gone after leave), width sweep 640/480/320/240/200/160/120 px (no sideways overflow, filter field usable, toolbar not clipped), 150-step resize storm, maximize/restore (columns fill the list), nested folders, search, inline rename, unsaved marker, dark theme |
| Bench 10 / 100 editors | complete |
| Bench 50 editors | complete |
| Bench 500 editors | **partial**: open (230 s) and activation (p50 11.5 / p95 20.2 ms) completed; tree update, search and hover at 500 did not finish; the run stalled and was stopped. Not verified for beta.3; beta.1 numbers above remain the only 500-editor figures for those operations |

## Performance, beta.3 vs beta.2 (ms; p50 / p95)
| Editors | Activation | Tree update | Search | Hover render |
|---|---|---|---|---|
| 10 | 0.19 / 0.42 (was 0.16 / 0.34) | 5.1 / 11.6 (5.0 / 6.7) | 1.7 / 3.8 (1.7 / 3.9) | 20.9 / 43.6 (15.3 / 25.5) |
| 100 | 0.25 / 1.08 (0.25 / 0.43) | 5.1 / 34.8 (3.6 / 6.0) | 11.9 / 24.4 (9.1 / 21.0) | 39.5 / 56.1 (11.9 / 24.3) |

Hover render is slower (the tooltip now builds a header and highlighted text widget; still well under the 100 ms target) and tree-update p95 at 100 editors rose from 6 to 35 ms (row painting with colors; under the 50 ms target). Single runs on a shared Docker VM with other workloads: indicative only.

## Verified / not verified
Verified: Linux aarch64, DBeaver CE 26.2.4, GTK/Xvfb, light and the DBeaver dark theme. Not verified: Windows, native macOS, x86_64, high-DPI/display scaling (no scaling run was made), real pointer-driven sash dragging (the sidebar width was changed through the E4 sash weights, as dragging does), real pointer drag and drop, DBeaver other than 26.2.4, SQL Ghost Text coexistence, live recoloring after editing a connection's color in the dialog (the listener is implemented; not exercised), the three install paths for beta.3 (see release notes on GitHub for what was checked).

## Independent visual review
A separate review agent inspected the 19 real screenshots: no P0. Findings and disposition: below 200 px DBeaver itself collapses the stack header and the toolbar's overflow wraps onto a second row, rows are truncated (limitation, below 200 px the sidebar is not practical); close "X" is always visible (inherited from Vertical Tabs, unchanged); dirty marker is a literal "*" (inherited); the short hover is about 240 px wide because it adapts to content (the 350-450 px range applies to longer scripts; this deviates from the brief); the list does not right-align the close column when maximized (fixed after the review; asserted in the `visual` phase).

# 1.0.0-rc.2 evidence
Results: `docs/evidence/v1.0.0-rc.2/`. Harness: `tools/it/lifecycle.sh` with `itest-lifecycle/`. Single runs, Linux/Xvfb.

UI-driven flow after a restart (9 connected scripts, nested folders, 4 pins, 2 aliases, 1 group):
| | plain DBeaver | rc.2 | rc.2 + SQL Ghost Text |
|---|---|---|---|
| editors left on missing files at the end | 8 of 9 | 0 | 0 |
| plug-in entries on missing files | - | 0 | 0 |
| longest UI stall, F2 rename script / folder | 48 / 28 ms | 67 / 20 ms | 39 / 41 ms |
| longest UI stall, drag folder / script | 317 / 306 ms | 316 / 316 ms | 316 / 307 ms |
| longest UI stall, Delete script / folder | 22 / 42 ms | 44 / 44 ms | 40 / 23 ms |

Folder rename with 99 unloaded editors: 31 ms plain, 152 ms rc.2 (replacing the editors). Deleting a file with unsaved text keeps the editor and the text in both.

# 1.0.0-rc.1 evidence
Build of commit 0932e2d. Logs in docs/evidence/v1.0.0/. Linux aarch64, DBeaver CE 26.2.4, GTK/Xvfb, container without network.

| Gate | Result |
|---|---|
| main, restart, corrupt (Portable ZIP) | 0 failures |
| main (Standard ZIP) | 0 failures |
| visual: native colors, hover, width sweep, resize, light/dark | 0 failures |
| gate: pointer drag of one and of two selected tabs, folder into own subfolder rejected, 15 hover/view cycles without leaked SWT resources, SQL Ghost Text 3.3.0 active alongside | 0 failures |

Not verified: Windows, native macOS, x86_64 (#6), high-DPI (#17), 500-editor tree/search/hover timings (#16), DBeaver other than 26.2.4.
