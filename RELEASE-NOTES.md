# Release notes

## 1.0.0-rc.3 (pre-release)
Five fixes for the folders and rows of the Workspace Tabs view:
1. A renamed folder shows its new name at once.
2. The selection no longer jumps to the active script when the list redraws.
3. A click on the row below a hovered folder is no longer lost to its tooltip (row tooltips are removed; the SQL preview for scripts stays).
4. The Delete key works on a folder that contains subfolders: it closes the scripts in it and in its subfolders.
5. With "open at double click" set, a double click opens the script instead of starting a rename (F2 still renames).

**Still unresolved, not claimed fixed:**
- A freeze of about a minute when renaming or deleting folders, reported with rc.2, has not been reproduced (#18).
- A report that deleting a parent folder removed an inner folder instead has not been reproduced (#18). Fixes 2 and 3 remove two ways the wrong row could stay selected, but whether that caused the report is not established. **Check which row is highlighted before deleting.**
- Three connection-colour checks of the integration suite fail on this build and on rc.2 (#21). It is not yet established whether the product or the test is wrong.

If DBeaver freezes or a file operation hits the wrong folder, please add the DBeaver log to #18.

## 1.0.0-rc.2 (pre-release)
Fixes stale entries after renaming, moving or deleting scripts and folders. Pins, aliases and folders now follow the file; deleted scripts disappear. No visual change.

**The reported freeze (#18) is not reproduced and is not claimed fixed.** If DBeaver becomes sluggish during a file operation, please add the DBeaver log and, if possible, a thread dump to #18.

Notes:
- Open a lot of scripts in one folder and deleting or moving that folder is slow in DBeaver itself, with or without this plug-in.
- DBeaver drops the connection binding of scripts when their folder is renamed or moved, with or without this plug-in.
- An editor replaced because its file moved shows the file name only until you open it.

Verified on this build (Linux aarch64, DBeaver CE 26.2.4, GTK/Xvfb): unit tests; integration phases main, restart, corrupt-state recovery, visual and gate; install from the Standard ZIP; and rename, drag-move and delete through DBeaver's Projects view after a restart, with plain DBeaver, Workspace Tabs, and Workspace Tabs plus SQL Ghost Text 3.3.0. Windows and macOS are not verified.

## 1.0.0-rc.1 (pre-release)
Release candidate: beta.3 as accepted, plus a fix for dragging several selected tabs at once. No visual change.

Verified on this exact build (Linux aarch64, DBeaver CE 26.2.4, GTK/Xvfb): integration phases main, restart, corrupt-state recovery, visual (colors, hover, resizing, light and dark) and gate (real pointer drag and drop, SWT resource leaks, SQL Ghost Text 3.3.0 side by side); install from the Standard and Portable ZIPs.

Why not stable 1.0.0: Windows, native macOS and x86_64 have not been verified (issue #6). High-DPI is also unverified (#17), and the 500-editor measurements are incomplete (#16).

## 1.0.0-beta.3 (pre-release)
Native look and layout stabilization of beta.2. See CHANGELOG.md and docs/EVIDENCE.md (beta.3 section) for results, before/after screenshots and known limitations. Three changes: (1) rows are colored exactly like DBeaver's native colored editor tabs, (2) the hover preview is a compact tooltip, (3) the view and toolbar adapt to the sidebar width (name column flexes, toolbar reduced to icon actions, filter toggles moved to the view menu). Unchanged: folders, drag and drop, rename, search, persistence. Install as before (Portable or Standard ZIP, or the update site). Still a pre-release; not a stable 1.0.0.

## 1.0.0-beta.2 (pre-release)

Adds a Portable (offline) ZIP next to the Standard ZIP; no functional change.

## 1.0.0-beta.1 (pre-release)

First release of the DBeaver Workspace Tabs fork of Vertical Tabs.

New: nested virtual folders with counts and colors, drag and drop without modifier keys, inline rename (double click, F2), SQL hover preview, instant search over names, aliases, folders, connections and SQL text, persistent state with backup/quarantine recovery, migration of upstream settings, undo/redo of organization actions.

Changed: one-level groups replaced by the folder model; full-tree refresh replaced by coalesced incremental refresh; persistence keyed by stable editor identity.

Removed: ABAP companion plug-in, release-notes editor, donation link.

Why pre-release: P0 functionality passes the automated real-DBeaver suite, but a real mouse drag-and-drop run, dark theme, Windows/macOS runs and SQL Ghost Text compatibility are not verified, and search at 500 editors exceeds its target. See docs/EVIDENCE.md.

Compatibility: DBeaver CE 26.2.4 tested. Java 21.
