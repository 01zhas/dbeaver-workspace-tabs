# Changelog

## Unreleased
- **Added:** panel folders mirror DBeaver's Scripts folder. Subfolders of Scripts that hold scripts appear in the panel as folders, with their scripts as "closed" rows (about 3 s after start, and whenever files or folders are added to Scripts). This only edits the panel: no file is touched, scripts you already put into a panel folder stay there, and scripts directly in Scripts are not imported.
- **Added:** moving scripts or folders in the panel (drag and drop, "Move to top level", new folder from selection), renaming a folder, deleting a folder (its scripts move up one level) and undo/redo now move the script files to the matching Scripts subfolder, creating or removing (when empty) folders as needed. Scripts are moved one by one, which keeps their connection (renaming a whole directory would lose it, see #20). A file is never overwritten: if the name is taken, or the script has unsaved text, the file stays and you are told. "Move files to match folders" (menu "Scripts folder") retries for the selected folders or scripts. Nothing is moved at startup or by the import above.
- **Added:** double click on a folder makes it the current project: its scripts open and the editors of all other scripts, in other folders and at the top level, close. They stay in the panel as closed rows; pinned scripts stay open. Unsaved scripts ask before closing. "Activate folder" in the menu does the same.
- **Changed:** a new script always belongs to a folder. Without a selected folder it goes to the folder activated last; if there is none you pick a folder or name a new one. The file is created on disk in a matching subfolder of DBeaver's Scripts folder (created when missing).
- **Fixed:** "Activate folder" and "Open editors" opened archived scripts of the folder, although the panel hides them (found live: the folder showed (0) and an editor of a hidden script appeared). Archived scripts and folders are now skipped.
- **Fixed:** top-level scripts that were open when DBeaver ended without restoring their editors (a crash, a kill, or a start without "reopen editors") vanished from the panel, which looked like lost scripts (#40). The panel now remembers which scripts had an editor at the last save and lists those as "closed" rows. Scripts lost this way before this version stay in `workspace-state.xml`; open them from DBeaver's Scripts folder once and they are tracked again.
- **Changed:** "Unarchive" is only offered in the context menu while "Show archived" is on (before, it was shown next to "Archive" all the time).
- **Fixed:** cancelling the "Save?" prompt when closing a script with the row's X button left the editor open but turned its row into a "closed" row.
- **Fixed:** "Delete script file…" on a pinned open script did nothing (the script was mistaken for one whose close was cancelled); it now deletes it (#37).
- **Added:** "Activate folder (work only on it)" in a folder's "Folder editors" menu. The folder works like a project: its closed scripts are opened and the editors of every other folder are closed. All scripts stay in the panel as closed rows, so switching back is one click. Scripts at the top level and pinned scripts stay as they are. Unsaved scripts ask before closing; if you cancel, that script stays open, so no text is lost.
- **Added:** "Delete script file..." on a script row (open or closed). After a confirmation (default Cancel) the editor is closed and the file is deleted from disk; the row disappears. Unsaved text asks first. "Remove from panel" still keeps the file.
- **Fixed:** a click on the SQL preview header (shown over the rows when there is no room beside the list) now closes the preview instead of being swallowed (#22).
- **Added:** "Report issue…" in the view menu (replaces "Feedback, Bugs & Enhancements"). It shows a short editable report (plug-in, its version, DBeaver version, platform) and copies it to the clipboard. Nothing else is collected or sent.
- **Added:** "New script" in the Workspace Tabs toolbar, on a folder's right-click menu and on Ctrl+N in the view. It creates a SQL script in the selected folder (or at the top level) without asking: with the connection most scripts of that folder use, else the connection of the active editor, else DBeaver's connection dialog. The toolbar arrow lists the folder's connections, most used first, with "Other connection..."; "New script with connection..." in the right-click menu always asks. Uses DBeaver's own dialog and script creation, so templates and the script folder follow DBeaver's settings.
- **Added:** a 4 px accent bar on the selected script row, in the connection color or, without one, a darker shade of the theme's selection color. Preference `accent` of `com.abapblog.verticaltabs` (default on) switches it off.
- **Added:** archive. Right-click folders or scripts, then "Archive (hide, can be restored)", to hide them from the panel. Nothing is deleted, moved or closed, and the place and order are kept. "Show archived" in the view menu lists them marked "archived"; "Unarchive" brings them back. Archived items are not counted in folder counters. Archive and unarchive can be undone.
- **Changed:** closing a script editor in any way (tab X, Ctrl+W, Close All) now leaves the script in the panel as a "closed" row instead of dropping it, and it can be archived, renamed, moved or removed from the panel from there. Before, only pinned scripts stayed.
- **Fixed:** scripts that sat in folders but had no open editor (closed in an earlier version, or not restored) were not listed after an update, so the folders looked empty. They are listed again as closed rows.
- **Changed:** the right-click menu is grouped: scripts and rename/close/archive stay on top; folder actions are under "Folder", opening and closing a folder's editors under "Folder editors", pin actions under "Pins", name/path actions under "Copy and reveal". "Close folder editors" is now "Close editors (keep in panel)".
- **Added:** "Close folder editors (keep in panel)" and "Open folder editors" on a folder's right-click menu. The first closes the open editors of the folder and its subfolders, so they leave the editor strip, while the scripts stay in the panel as rows marked "closed". The rows are saved with the workspace and are still there after a restart. A closed row opens on click or double click, can be renamed in place (the file is renamed), moved by drag and drop, and removed from the panel with Delete (the file is not deleted). "Open folder editors" reopens the whole folder. Only workspace script files are closed; consoles and other editors stay open, and unsaved scripts ask before closing.
- **Changed:** the Delete key on a folder now removes the folder the same way as "Delete folder (keeps scripts)": its subfolders and scripts move up one level and no script is closed. Before, it closed every script in the folder and in all its subfolders, and left the folders. On a script, Delete still closes it (#18).

## 1.0.0-rc.3
- **Fixed:** a renamed folder kept its old name until an unrelated rebuild of the list.
- **Fixed:** every redraw of the list moved the selection to the active script.
- **Fixed:** a folder tooltip opened over the next row and swallowed the click meant for it. Row tooltips are removed.
- **Fixed:** the Delete key on a folder with subfolders failed with ClassCastException.
- **Fixed:** with "open at double click", a double click started a rename instead of opening.
- Unresolved: the reported freeze and wrong-folder deletion (#18); three colour checks (#21).

## 1.0.0-rc.2
- **Fixed:** renaming, moving or deleting a script or folder left Workspace Tabs out of date when the editor had not been loaded since the last restart: rows, pins, aliases and folders stayed on the old path, and pinned tabs of deleted scripts remained. They now follow the file or disappear (#19, found while investigating #18).
- Editors that DBeaver leaves on the old path (restored, never loaded) are replaced by one on the new path, or closed when the file was deleted. They can move to the end of DBeaver's own editor tab bar. Editors with unsaved text are never touched.
- A folder move now updates all its entries in one pass.

## 1.0.0-rc.1
Release candidate of 1.0.0: the accepted beta.3 look and behaviour, plus one fix.
- **Fixed:** dragging a multi-selection moved only the tab under the pointer. Activating on mouse down collapsed the selection before the drag began; a press on an already selected row of a multi-selection now activates on mouse up.
- Release gates added to the real-DBeaver suite: pointer-driven drag and drop, SWT resource lifecycle, coexistence with SQL Ghost Text 3.3.0.

## 1.0.0-beta.3
Native look and layout stabilization.
- **Connection colors:** rows reproduce DBeaver's own colored editor tabs. The color comes from the same resolution (connection color, then connection type), is blended with the same arithmetic as `DBeaverCTabFolderRenderer` (unselected: tinted fill, hover: lighter, selected: the connection color), and follows the light/dark theme. It updates when connections or colors change. Verified pixel-equal to the native tabs in the real-DBeaver integration test (light and dark). No dots, strips or custom palette.
- **Hover preview:** a compact IDE-style tooltip (about 440 x 200 px at most, 8 lines, minimal header, theme colors and native SQL highlighting, "N more lines" indicator), 500 ms delay, placed beside the list, no flicker between rows, never activates, connects or runs anything.
- **Layout:** the name column now flexes with the view; fixed wide columns and the table header (the cause of sideways scrolling and clipping) are gone; the toolbar keeps only icon actions (New folder, Undo, Expand, Collapse, Sort) and the filter toggles moved to the view menu, so the toolbar fits narrow sidebars. Verified from 640 down to 120 px, continuous resizing, maximize/restore.
- Integration test harness: new `visual` phase (colored connections, sidebar width sweep, resize storm, hover geometry, dark theme, screenshots).

## 1.0.0-beta.2
Adds the Portable (offline) ZIP next to the Standard ZIP; feature carries no remote URLs. No functional change.

## 1.0.0-beta.1
First release of the fork. Virtual nested folders, drag and drop, inline rename, SQL hover preview, instant search, persistent state with recovery and upstream migration. See RELEASE-NOTES.md.
