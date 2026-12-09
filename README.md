# DBeaver Workspace Tabs

Fork of [Vertical Tabs](https://github.com/fidley/VerticalTabs) (MIT) for DBeaver: organize dozens or hundreds of open SQL editors in virtual, nested folders.

P0 features: virtual nested folders (toolbar/context menu, drag and drop without modifier keys, manual order, counts, colors, expansion state), inline rename (double click or F2, Enter/Escape, no dialog), SQL hover preview (reads the live document, never activates the editor or touches a database), instant search over names, aliases, folders, connections and SQL text, and persistence with recovery and upstream migration.

- Install and migrate: [docs/INSTALL.md](docs/INSTALL.md)
- Upstream audit and architecture: [docs/AUDIT.md](docs/AUDIT.md)
- Performance and test evidence: [docs/EVIDENCE.md](docs/EVIDENCE.md)
- Release notes: [RELEASE-NOTES.md](RELEASE-NOTES.md)

Build and test: `./build.sh test` (unit), `tools/package.sh` (p2 update site zip), `tools/it/package-it.sh && tools/it/run.sh` (real DBeaver in a disposable Xvfb container).
