# Contributing

Small project, small process.

1. Open or pick an issue. One branch per issue (`fix/<n>-<topic>`, `feat/<n>-<topic>`), pull request to `main`.
2. Build and unit tests: `./build.sh test` (needs JDK 21 and a DBeaver CE install; set `DBEAVER_PLUGIN_DIR`).
3. UI-affecting changes: run `tools/it/package-it.sh && tools/it/run.sh` (Docker; real DBeaver under Xvfb, never your own DBeaver).
4. Add a test with every fix. Never log or persist SQL text.
5. Versions follow semver. Update `CHANGELOG.md`.

Upstream sync: `git fetch upstream && git merge upstream/main` on a branch; resolve against the model-owned structure in `workspace/`.
