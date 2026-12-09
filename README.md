<p align="center"><img src="docs/media/workspace-tabs-mark.svg" width="96" alt="Workspace Tabs logo"></p>

# DBeaver Workspace Tabs

Organize dozens or hundreds of open SQL editors in DBeaver: nested folders, inline rename, hover preview of the real SQL, instant search.
A fork of [Vertical Tabs](https://github.com/fidley/VerticalTabs) by Łukasz Pęgiel (MIT). Independent of SQL Ghost Text.

**Status: 1.0.0-beta.1 (pre-release).** See [known limitations](#known-limitations).

![Demo: folders, hover preview, search](docs/media/demo.gif)

## Features
| | |
|---|---|
| Virtual nested folders | Create from the toolbar or context menu, rename, delete, color, expand/collapse, tab counts. Nothing moves on disk; deleting a folder moves its tabs to the parent and closes nothing. |
| Drag and drop | Move one or many tabs and folders, no modifier key, manual order. Cycles are rejected. |
| Inline rename | Single click activates, double click or F2 edits in place, Enter confirms, Escape cancels. Saved scripts are renamed through the Eclipse resource API; consoles get a persistent alias. Unsaved SQL, caret, undo history and connection are kept: for an editor with unsaved changes the new name shows at once and the file is renamed on save. |
| SQL hover preview | After 350 ms (configurable) shows script, connection, dirty state and highlighted SQL from the live document, including unsaved edits. Never activates the editor, runs SQL or touches a database. Hides on Escape, pointer exit or activation. |
| Instant search | Case-insensitive substring over names, aliases, SQL text, folders and connection names (this also finds schema/table identifiers in SQL). Includes collapsed folders and unsaved text; clearing restores the previous expansion. |
| Persistence | Order, folders, aliases, pins and expansion survive restarts; stable editor identity; atomic writes with backup; corrupt state is quarantined; upstream Vertical Tabs settings are migrated. |
| Undo | Undo/redo for organization actions. |

## Install
Supported: DBeaver Community 26.2.x (tested on 26.2.4). Details and migration: [docs/INSTALL.md](docs/INSTALL.md).

Help > Install New Software > Add, location `https://01zhas.github.io/dbeaver-workspace-tabs/update/`, select **Workspace Tabs**. Or download from [Releases](https://github.com/01zhas/dbeaver-workspace-tabs/releases) and use Add > Archive: the **Standard** ZIP also adds the update site; the **Portable** ZIP is fully offline and adds nothing. Verify downloads against `SHA256SUMS.txt`.

## Keyboard
| Key | Action |
|---|---|
| F2 | Rename selected tab or folder |
| Double click | Rename in place |
| Enter / Escape | Confirm / cancel rename; Escape also hides the preview |
| Ctrl/Cmd+Z, Ctrl/Cmd+Shift+Z | Undo / redo organization |

## Architecture
A pure-Java `WorkspaceModel` owns folders, order, aliases, pins and expansion, with validated moves and snapshot undo. `WorkspaceStore` persists it as XML (atomic write, backup, quarantine, upstream migration). The upstream Eclipse view, tree, columns, pinning and preferences are kept and driven from the model with coalesced incremental refresh. `SearchIndex` and `SqlPreview` read documents in memory only; unloaded editors are read by a background job. Details: [docs/AUDIT.md](docs/AUDIT.md).

## Performance
Real DBeaver 26.2.4, Docker/Xvfb on an M3 Pro, 11 CPUs. p95 in ms:

| Editors | Activation | Tree update | Search | Hover |
|---|---|---|---|---|
| 10 | 0.34 | 6.7 | 3.9 | 25.5 |
| 100 | 0.43 | 6.0 | 21.0 | 24.3 |
| 500 | 19.6 | 29.3 | 106.1 | 38.1 |

Full method and raw logs: [docs/EVIDENCE.md](docs/EVIDENCE.md).

## Known limitations
- Search p95 at 500 editors is 106 ms (target 100); activation at 500 editors is 19.6 ms (target 20).
- Not verified: Windows, native macOS, a real mouse drag-and-drop gesture, dark theme, SQL Ghost Text side by side, DBeaver versions other than 26.2.4.
- DBeaver 26.3.0 is not supported or tested ([#11](https://github.com/01zhas/dbeaver-workspace-tabs/issues/11)).
- Escape did not hide the preview in one test with the view maximized.
- The "Cl"/"Pin" columns and a `<none>` connection label come from upstream's layout.
See [open issues](https://github.com/01zhas/dbeaver-workspace-tabs/issues).

## Roadmap
P1: recent and recently closed tabs, bulk actions, connection badges, close group/others, compact mode, configurable shortcuts, theme checks.

## Upstream attribution
Fork of [fidley/VerticalTabs](https://github.com/fidley/VerticalTabs), MIT, Copyright (c) 2023 Łukasz Pęgiel; license retained in [LICENSE](LICENSE), see [NOTICE.md](NOTICE.md). Differences: [docs/AUDIT.md](docs/AUDIT.md). Sync upstream with `git fetch upstream && git merge upstream/main`.

## Development
`./build.sh test` (unit), `tools/package.sh` (update site), `tools/it/package-it.sh && tools/it/run.sh` (real DBeaver in Docker). See [CONTRIBUTING.md](CONTRIBUTING.md), [SECURITY.md](SECURITY.md), [CHANGELOG.md](CHANGELOG.md).
