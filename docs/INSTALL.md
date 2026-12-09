# Install and migrate

## Which download?
| File | Use when |
|---|---|
| Update site `https://01zhas.github.io/dbeaver-workspace-tabs/update/` | Online install and updates (recommended). |
| `workspace-tabs-<version>.zip` (**Standard**) | You want a file install that also adds the update site for later updates. |
| `workspace-tabs-<version>-portable.zip` (**Portable, offline**) | No or restricted Internet. Installs, upgrades and rolls back from the file alone and adds no update site. |

Standard and Portable carry the same plug-in; only the update-site reference differs. Check downloads against `SHA256SUMS.txt`.

1. DBeaver: Help > Install New Software > Add > Archive, choose the ZIP. For the Portable ZIP also clear "Contact all update sites during install to find required software" so the installer reads only the file.
2. Select "Workspace Tabs" and finish; restart DBeaver.
3. Open the view: Window > Show View > Workspace Tabs.

## Upgrading from Vertical Tabs
The bundle and feature ids are unchanged, so the install upgrades the upstream plug-in in place.
On first start the old `contentProviderMemento.xml` is read: tab pins are kept and old groups become top-level folders.
The upstream file is not modified or deleted.

## Where state lives
`<workspace>/.metadata/.plugins/com.abapblog.verticaltabs/workspace-state.xml` (+ `.bak`). A corrupt file is moved aside as `workspace-state.xml.corrupt-<timestamp>` (last 3 kept) and the view starts empty; the backup is tried first.
SQL text is only held in memory for search and preview. It is never written to the state file or to logs.

## Behaviour notes
- Deleting a folder moves its tabs to the parent; no editor is closed and no file is touched.
- Renaming a saved script renames the file. If the editor has unsaved changes, the new name shows at once and the file is renamed when you save (moving the file earlier would discard the unsaved text in Eclipse).
- Consoles and other non-file editors get a persistent display alias.
- Preferences: Window > Preferences > Vertical Tabs (hover on/off, delay 350 ms, lines 30).

## Uninstall
Help > About > Installation Details > select Workspace Tabs > Uninstall.
