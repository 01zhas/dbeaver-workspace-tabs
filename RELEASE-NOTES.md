# Release notes

## 1.0.0-beta.2 (pre-release)

Adds a Portable (offline) ZIP next to the Standard ZIP; no functional change.

## 1.0.0-beta.1 (pre-release)

First release of the DBeaver Workspace Tabs fork of Vertical Tabs.

New: nested virtual folders with counts and colors, drag and drop without modifier keys, inline rename (double click, F2), SQL hover preview, instant search over names, aliases, folders, connections and SQL text, persistent state with backup/quarantine recovery, migration of upstream settings, undo/redo of organization actions.

Changed: one-level groups replaced by the folder model; full-tree refresh replaced by coalesced incremental refresh; persistence keyed by stable editor identity.

Removed: ABAP companion plug-in, release-notes editor, donation link.

Why pre-release: P0 functionality passes the automated real-DBeaver suite, but a real mouse drag-and-drop run, dark theme, Windows/macOS runs and SQL Ghost Text compatibility are not verified, and search at 500 editors exceeds its target. See docs/EVIDENCE.md.

Compatibility: DBeaver CE 26.2.4 tested. Java 21.
