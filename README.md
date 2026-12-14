<p align="center"><img src="docs/media/workspace-tabs-mark.svg" width="88" height="88" alt=""></p>

<h1 align="center">Workspace Tabs</h1>

<p align="center"><strong>Organize dozens of open DBeaver SQL editors: nested folders, inline rename, hover preview of the real SQL, instant search.</strong></p>

<p align="center">
  <img alt="Status: 1.0.0-rc.3" src="https://img.shields.io/badge/status-1.0.0--rc.3-orange?style=flat-square"> 
  <a href="#install"><img alt="DBeaver CE 26.2" src="https://img.shields.io/badge/DBeaver%20CE-26.2-2E8B74?style=flat-square"></a> 
  <a href="#install"><img alt="Java 21+" src="https://img.shields.io/badge/Java-21%2B-0969da?style=flat-square"></a> 
  <a href="LICENSE"><img alt="Apache-2.0" src="https://img.shields.io/badge/license-Apache--2.0-blue?style=flat-square"></a> 
  <a href="https://github.com/01zhas/dbeaver-workspace-tabs/stargazers"><img alt="GitHub stars" src="https://img.shields.io/github/stars/01zhas/dbeaver-workspace-tabs?style=flat-square"></a>
</p>

<p align="center">
  <a href="#install">Install</a> ·
  <a href="#features">Features</a> ·
  <a href="#keyboard">Keyboard</a> ·
  <a href="#performance">Performance</a> ·
  <a href="#known-limitations">Limitations</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

**Status: 1.0.0-rc.3 (release candidate, pre-release).** A reported freeze and wrong-folder deletion are unresolved ([#18](https://github.com/01zhas/dbeaver-workspace-tabs/issues/18)). Verified on Linux; Windows and macOS are not yet verified. See [known limitations](#known-limitations).

## Native connection colors
Rows use the same colors as DBeaver\'s own editor tabs (connection color, else connection type color; light and dark; hover and selected states) and update live. No extra dots or strips. The integration test compares pixels of the native tab and the vertical row.

![Native tabs next to vertical rows, colored by connection](docs/media/colors.png)

## Features
| | |
|---|---|
| Virtual nested folders | Create from the toolbar or context menu, rename, delete, color, expand/collapse, tab counts. Nothing moves on disk; deleting a folder (context menu or the Delete key) moves its tabs to the parent and closes nothing. |
| Drag and drop | Move one or many tabs and folders, no modifier key, manual order. Cycles are rejected. |
| Inline rename | Single click activates, double click or F2 edits in place, Enter confirms, Escape cancels. Saved scripts are renamed through the Eclipse resource API; consoles get a persistent alias. Unsaved SQL, caret, undo history and connection are kept: for an editor with unsaved changes the new name shows at once and the file is renamed on save. |
| SQL hover preview | After 500 ms (configurable) a compact IDE-style tooltip (at most about 440 x 200 px, 8 lines, "N more lines" indicator) shows script, connection, dirty state and highlighted SQL from the live document, including unsaved edits. Never activates the editor, runs SQL or touches a database. Hides on Escape, pointer exit, scroll or activation. |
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
- A freeze of about a minute on folder rename and delete, and a report of the wrong folder being deleted, are not reproduced or fixed ([#18](https://github.com/01zhas/dbeaver-workspace-tabs/issues/18)). Check which row is highlighted before deleting.
- Three connection-colour checks of the integration suite fail ([#21](https://github.com/01zhas/dbeaver-workspace-tabs/issues/21)).
- When the view is too wide for the SQL preview to open beside it, the preview may cover rows below ([#22](https://github.com/01zhas/dbeaver-workspace-tabs/issues/22), not verified).
- Search p95 at 500 editors was 106 ms in beta.1 (target 100); not re-measured in beta.3.
- Not verified: Windows, native macOS, x86_64, high-DPI scaling, a real mouse drag-and-drop gesture, SQL Ghost Text side by side, DBeaver versions other than 26.2.4. Light and DBeaver dark theme are verified on Linux.
- Below about 200 px sidebar width DBeaver collapses the stack header and the toolbar wraps; rows are truncated. Use 240 px or wider.
- beta.3 performance at 500 editors was only partly measured (open and activation); see docs/EVIDENCE.md.
- DBeaver 26.3.0 is not supported or tested ([#11](https://github.com/01zhas/dbeaver-workspace-tabs/issues/11)).
- Escape did not hide the preview in one test with the view maximized.
- The "Cl"/"Pin" columns and a `<none>` connection label come from upstream's layout.
See [open issues](https://github.com/01zhas/dbeaver-workspace-tabs/issues).

## Roadmap
P1: recent and recently closed tabs, bulk actions, connection badges, close group/others, compact mode, configurable shortcuts, theme checks.

## The DBeaver plug-in suite

Six plug-ins by the same author. Each installs and updates on its own; [Platypus](https://github.com/01zhas/dbeaver-platypus) installs them together.

<p align="center"><img src="docs/media/suite.png" alt="Marks of the six plug-ins: SQL Ghost Text, Data Profiler, Workspace Tabs, Multi-Caret, JSON Tools, Platypus" width="900"></p>

| Plug-in | What it adds |
|---|---|
| **[SQL Ghost Text](https://github.com/01zhas/dbeaver-sql-autocomplete)** | Finishes the SQL statement you were about to write |
| **[Data Profiler](https://github.com/01zhas/dbeaver-data-profiler)** | Profile columns and chart results |
| **Workspace Tabs** (this plug-in) | Folders, search and preview for open editors |
| **[Multi-Caret](https://github.com/01zhas/dbeaver-multi-caret)** | Many carets and one-step SQL wrapping |
| **[JSON Tools](https://github.com/01zhas/dbeaver-json-tools)** | JSON tree, search and copy path as SQL |
| **[Platypus](https://github.com/01zhas/dbeaver-platypus)** | One install for the whole suite |

## Upstream attribution
Fork of [fidley/VerticalTabs](https://github.com/fidley/VerticalTabs), MIT, Copyright (c) 2023 Łukasz Pęgiel; license retained in [LICENSE](LICENSE), see [NOTICE.md](NOTICE.md). Differences: [docs/AUDIT.md](docs/AUDIT.md). Sync upstream with `git fetch upstream && git merge upstream/main`.

## Development
`./build.sh test` (unit), `tools/package.sh` (update site), `tools/it/package-it.sh && tools/it/run.sh` (real DBeaver in Docker). See [CONTRIBUTING.md](CONTRIBUTING.md), [SECURITY.md](SECURITY.md), [CHANGELOG.md](CHANGELOG.md).
