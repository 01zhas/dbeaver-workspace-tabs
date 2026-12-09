# Upstream audit: fidley/VerticalTabs

License: MIT (c) 2023 Lukasz Pegiel. Retained in LICENSE; attribution in NOTICE.md. Compatible with this fork's MIT license.

Build: Tycho/Maven upstream. This fork compiles with `javac --release 21` against the installed DBeaver plug-ins and publishes p2 with the Eclipse publisher applications (no network build).

Architecture (kept): Eclipse view with FilteredTree/TreeViewer, node classes (TabNode, GroupNode), part/property listeners, DnD, preference pages, split-editor handling, pinning.

Upstream gaps found: single-level groups only; modifier-key DnD; persistence by memento keyed with generated ids (breaks on rename); full tree rebuild per event; filter by title only; no inline rename by double click; no preview.

Changes: pure-Java `WorkspaceModel` owns folders/order/aliases/pins/expansion (cycle-safe moves, undo/redo); `WorkspaceStore` atomic XML with backup, quarantine and upstream migration; stable `EditorKey` identities; `SearchIndex`; `SqlPreview`; coalesced incremental refresh.

Compatibility: built and run against DBeaver CE 26.2.4 (Linux aarch64) only.
