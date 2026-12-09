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
