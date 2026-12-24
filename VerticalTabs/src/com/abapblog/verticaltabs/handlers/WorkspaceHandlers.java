package com.abapblog.verticaltabs.handlers;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.widgets.ColorDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.graphics.RGB;

import com.abapblog.verticaltabs.tree.CellEditingSupport;
import com.abapblog.verticaltabs.tree.TreeContentProvider;
import com.abapblog.verticaltabs.tree.nodes.ClosedTabNode;
import com.abapblog.verticaltabs.tree.nodes.GroupNode;
import com.abapblog.verticaltabs.tree.nodes.TabNode;
import com.abapblog.verticaltabs.views.VTView;
import com.abapblog.verticaltabs.workspace.WorkspaceModel;
import com.abapblog.verticaltabs.workspace.WorkspaceModel.Item;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

/** Folder and organisation commands. Each only edits the virtual model: no file is moved, no editor closed. */
public final class WorkspaceHandlers {
	private WorkspaceHandlers() {
	}

	private static IStructuredSelection selection() {
		return (IStructuredSelection) VTView.getTreeViewer().getSelection();
	}

	private static WorkspaceModel model() {
		return WorkspaceService.get().model();
	}

	/** Creates a folder at the end of {@code parent} and starts renaming it in place. */
	static void createAndEdit(String parent, String name, List<Item> adopt) {
		String id = model().createFolder(parent, name);
		if (adopt != null && !adopt.isEmpty()) {
			DiskSyncUi.sync(() -> model().move(adopt, id, -1));
		}
		model().setExpanded(id, true);
		TreeViewer v = VTView.getTreeViewer();
		TreeContentProvider.getNodesFactory().syncStructure();
		v.refresh();
		GroupNode node = TreeContentProvider.getNodesFactory().getFolderNode(id);
		if (node != null) {
			if (parent != WorkspaceModel.ROOT) {
				v.expandToLevel(node, 0);
			}
			v.setSelection(new org.eclipse.jface.viewers.StructuredSelection(node), true);
			Display.getDefault().asyncExec(() -> CellEditingSupport.setSelectedNodeNameEditable(node));
		}
	}

	/** New empty folder at the top level (toolbar), or inside the selected folder when one is selected. */
	public static class NewFolder extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			String parent = WorkspaceModel.ROOT;
			Object first = selection().getFirstElement();
			if (first instanceof GroupNode g) {
				parent = g.getFolderId();
			}
			createAndEdit(parent, "New folder", null);
			return null;
		}
	}

	/** Folder a new script goes to: the selected folder, the folder of the selected script, else the top level. */
	public static String targetFolder() {
		Object first = selection().getFirstElement();
		if (first instanceof GroupNode g) {
			return g.getFolderId();
		}
		String key = first instanceof TabNode t ? t.getKey() : first instanceof ClosedTabNode ct ? ct.getKey() : null;
		if (key != null && model().tab(key) != null) {
			String c = model().tab(key).container();
			if (c != null) {
				return c;
			}
		}
		return WorkspaceModel.ROOT;
	}

	private static org.eclipse.swt.widgets.Shell shell() {
		return VTView.getTreeViewer().getTree().getShell();
	}

	/** New SQL script with the folder's most common connection, else the current one, else asks. */
	public static class NewScript extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			com.abapblog.verticaltabs.workspace.NewScript.create(shell(), targetFolder(), null);
			return null;
		}
	}

	/** New SQL script: always asks for the connection in DBeaver's dialog. */
	public static class NewScriptWithConnection extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			com.abapblog.verticaltabs.workspace.NewScript.createWithDialog(shell(), targetFolder());
			return null;
		}
	}

	/** New top-level folder; the selected scripts move into it. */
	public static class NewFolderWithSelection extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			List<Item> items = new ArrayList<>();
			for (Object o : selection()) {
				if (o instanceof TabNode t) {
					items.add(Item.tab(t.getKey()));
				} else if (o instanceof ClosedTabNode c) {
					items.add(Item.tab(c.getKey()));
				}
			}
			createAndEdit(WorkspaceModel.ROOT, "New folder", items);
			return null;
		}
	}

	public static class DeleteFolder extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			for (Object o : selection().toArray()) {
				if (o instanceof GroupNode g) {
					DiskSyncUi.sync(() -> model().deleteFolder(g.getFolderId()));
				}
			}
			return null;
		}
	}

	public static class MoveToTopLevel extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			List<Item> items = new ArrayList<>();
			for (Object o : selection()) {
				if (o instanceof TabNode t) {
					items.add(Item.tab(t.getKey()));
				} else if (o instanceof ClosedTabNode c) {
					items.add(Item.tab(c.getKey()));
				} else if (o instanceof GroupNode g) {
					items.add(Item.folder(g.getFolderId()));
				}
			}
			DiskSyncUi.sync(() -> model().move(items, WorkspaceModel.ROOT, -1));
			return null;
		}
	}

	public static class FolderColor extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			List<GroupNode> folders = new ArrayList<>();
			for (Object o : selection()) {
				if (o instanceof GroupNode g) {
					folders.add(g);
				}
			}
			if (folders.isEmpty()) {
				return null;
			}
			ColorDialog dialog = new ColorDialog(VTView.getTreeViewer().getTree().getShell());
			dialog.setText("Folder color");
			RGB rgb = dialog.open();
			if (rgb != null) {
				String hex = String.format("#%02X%02X%02X", rgb.red, rgb.green, rgb.blue);
				for (GroupNode g : folders) {
					model().setFolderColor(g.getFolderId(), hex);
				}
			}
			return null;
		}
	}

	public static class ClearFolderColor extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			for (Object o : selection()) {
				if (o instanceof GroupNode g) {
					model().setFolderColor(g.getFolderId(), null);
				}
			}
			return null;
		}
	}

	private static List<Item> selectedItems() {
		List<Item> items = new ArrayList<>();
		for (Object o : selection()) {
			if (o instanceof TabNode t) {
				items.add(Item.tab(t.getKey()));
			} else if (o instanceof ClosedTabNode c) {
				items.add(Item.tab(c.getKey()));
			} else if (o instanceof GroupNode g) {
				items.add(Item.folder(g.getFolderId()));
			}
		}
		return items;
	}

	/** Rows (open and closed scripts) of a folder and its subfolders. */
	private static void collect(com.abapblog.verticaltabs.tree.nodes.ITreeNode node,
			List<com.abapblog.verticaltabs.tree.nodes.ITreeNode> into) {
		collect(node, into, false);
	}

	/** {@code skipArchived}: archived scripts and folders are hidden from the panel, so they are not acted on. */
	private static void collect(com.abapblog.verticaltabs.tree.nodes.ITreeNode node,
			List<com.abapblog.verticaltabs.tree.nodes.ITreeNode> into, boolean skipArchived) {
		for (com.abapblog.verticaltabs.tree.nodes.ITreeNode c : node.getChildren()) {
			if (c instanceof TabNode t) {
				if (!skipArchived || !model().isArchived(Item.tab(t.getKey()))) {
					into.add(c);
				}
			} else if (c instanceof ClosedTabNode k) {
				if (!skipArchived || !model().isArchived(Item.tab(k.getKey()))) {
					into.add(c);
				}
			} else if (!(skipArchived && c instanceof GroupNode g && model().isArchived(Item.folder(g.getFolderId())))) {
				collect(c, into, skipArchived);
			}
		}
	}

	private static List<com.abapblog.verticaltabs.tree.nodes.ITreeNode> selectedFolderRows() {
		return selectedFolderRows(false);
	}

	private static List<com.abapblog.verticaltabs.tree.nodes.ITreeNode> selectedFolderRows(boolean skipArchived) {
		List<com.abapblog.verticaltabs.tree.nodes.ITreeNode> rows = new ArrayList<>();
		for (Object o : selection()) {
			if (o instanceof GroupNode g) {
				collect(g, rows, skipArchived);
			}
		}
		return rows;
	}

	/**
	 * Closes the editors of the selected folders but keeps their scripts in the panel as rows without editor
	 * (saved with the workspace, so they are still there after a restart). Only workspace files are closed;
	 * consoles and other editors stay open. Unsaved scripts ask before closing; if the user cancels they stay open.
	 */
	public static class CloseFolderEditors extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			closeRows(selectedFolderRows());
			return null;
		}
	}

	/** Closes the editors of open, unpinned workspace scripts; they stay in the panel as closed rows. */
	static void closeRows(List<com.abapblog.verticaltabs.tree.nodes.ITreeNode> rows) {
		List<org.eclipse.ui.IEditorReference> refs = new ArrayList<>();
		List<String> keys = new ArrayList<>();
		for (var row : rows) {
			if (row instanceof TabNode t && !t.isPinned() && ClosedTabNode.fileOf(t.getKey()) != null
					&& !t.isClosed()) {
				model().setClosed(t.getKey(), true);
				keys.add(t.getKey());
				refs.add(t.getEditorReference());
			}
		}
		if (!refs.isEmpty()) {
			CloseEditor.closeEditors(refs.toArray(new org.eclipse.ui.IEditorReference[0]));
			for (String k : keys) { // a cancelled close leaves the editor open: it is not a closed row
				if (TreeContentProvider.getNodesFactory().getTabNodeByKey(k) != null) {
					model().setClosed(k, false);
				}
			}
		}
		TreeContentProvider.getNodesFactory().syncStructure();
		TreeContentProvider.refreshTree();
	}

	/**
	 * Treats the selected folder as the current project: the editors of all other scripts, in other folders
	 * and at the top level, are closed (they stay in the panel as closed rows) and the selected folder's closed
	 * scripts are opened. Pinned scripts are left alone. Also run by a double click on a folder. Unsaved scripts ask before closing, so no text is lost; if the user
	 * cancels, that script simply stays open.
	 */
	public static class ActivateFolder extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			GroupNode target = null;
			for (Object o : selection()) {
				if (o instanceof GroupNode g) {
					target = g;
					break;
				}
			}
			if (target == null) {
				return null;
			}
			activate(target.getFolderId());
			return null;
		}

		/** Makes a folder the active project: every other folder's editors close, this one's open. */
		public static void activate(String id) {
			List<com.abapblog.verticaltabs.tree.nodes.ITreeNode> others = new ArrayList<>();
			for (String key : new ArrayList<>(model().tabKeys())) {
				var info = model().tab(key);
				if (info == null || (!WorkspaceModel.ROOT.equals(info.container())
						&& model().isDescendant(info.container(), id))) {
					continue;
				}
				TabNode t = TreeContentProvider.getNodesFactory().getTabNodeByKey(key);
				if (t != null) {
					others.add(t);
				}
			}
			closeRows(others);
			com.abapblog.verticaltabs.workspace.NewScript.setActiveFolder(id);
			// the rows are re-read after the closes: the closes rebuild the tree
			GroupNode fresh = TreeContentProvider.getNodesFactory().getFolderNode(id);
			if (fresh != null) {
				List<com.abapblog.verticaltabs.tree.nodes.ITreeNode> rows = new ArrayList<>();
				collect(fresh, rows, true);
				openRows(rows);
			}
		}
	}

	/** Opens the closed scripts of the selected folders. */
	public static class OpenFolderEditors extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			// archived scripts are hidden: opening them would show editors the panel has no row for
			openRows(selectedFolderRows(true));
			return null;
		}
	}

	static void openRows(List<com.abapblog.verticaltabs.tree.nodes.ITreeNode> rows) {
		List<ClosedTabNode> closed = new ArrayList<>();
		for (var row : rows) {
			if (row instanceof ClosedTabNode c) {
				closed.add(c);
			}
		}
		for (int i = 0; i < closed.size(); i++) {
			closed.get(i).open(i == closed.size() - 1); // only the last one takes the focus
		}
		TreeContentProvider.getNodesFactory().syncStructure();
		TreeContentProvider.refreshTree();
	}

	/** Closes editors (unsaved text asks first), then deletes the files and forgets the rows of the scripts. */
	static void deleteFiles(List<String> keys, List<org.eclipse.ui.IEditorReference> refs,
			org.eclipse.swt.widgets.Shell shell) {
		String stamp = com.abapblog.verticaltabs.workspace.ScriptTrash.newStamp();
		if (!refs.isEmpty()) {
			CloseEditor.closeEditors(refs.toArray(new org.eclipse.ui.IEditorReference[0]));
		}
		for (String key : keys) {
			TabNode node = TreeContentProvider.getNodesFactory().getTabNodeByKey(key);
			// editor still open: close was cancelled, keep the script. A pinned script keeps its (closed) node, so
			// ask the page whether the editor is really still there instead of whether the node exists.
			if (node != null && node.getEditorReference() != null && isOpen(node.getEditorReference())) {
				continue;
			}
			try {
				var file = ClosedTabNode.fileOf(key);
				// kept for 30 days in the recovery folder; deleted for good only when that is not possible
				if (!com.abapblog.verticaltabs.workspace.ScriptTrash.trash(file, stamp)) {
					file.delete(true, null);
				}
				model().forgetTab(key);
			} catch (org.eclipse.core.runtime.CoreException e) {
				org.eclipse.jface.dialogs.MessageDialog.openError(shell, "Delete script file", e.getMessage());
			}
		}
		TreeContentProvider.getNodesFactory().syncStructure();
		TreeContentProvider.refreshTree();
	}

	private static boolean isOpen(org.eclipse.ui.IEditorReference ref) {
		var win = org.eclipse.ui.PlatformUI.getWorkbench().getActiveWorkbenchWindow();
		var page = win == null ? null : win.getActivePage();
		return page != null && java.util.Arrays.asList(page.getEditorReferences()).contains(ref);
	}

	/** Without confirmation or open editors: for closed rows (used by the integration test). */
	public static void deleteFiles(List<String> keys) {
		deleteFiles(keys, new ArrayList<>(), VTView.getTreeViewer().getTree().getShell());
	}

	/**
	 * Deletes the files of the selected scripts after a confirmation (the default answer is No). Editors are closed
	 * first; a script whose close was cancelled (unsaved text) is kept. The rows disappear with the files.
	 */
	public static class DeleteScripts extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			List<String> keys = new ArrayList<>();
			List<String> names = new ArrayList<>();
			List<org.eclipse.ui.IEditorReference> refs = new ArrayList<>();
			List<String> folders = new ArrayList<>();
			List<Object> targets = new ArrayList<>(java.util.Arrays.asList(selection().toArray()));
			for (Object o : selection().toArray()) {
				if (o instanceof GroupNode g) {
					folders.add(g.getFolderId());
					List<com.abapblog.verticaltabs.tree.nodes.ITreeNode> rows = new ArrayList<>();
					collect(g, rows, false);
					targets.addAll(rows);
				}
			}
			for (Object o : targets) {
				String key = o instanceof TabNode t ? t.getKey() : o instanceof ClosedTabNode c ? c.getKey() : null;
				if (key != null && keys.contains(key)) {
					continue;
				}
				var file = key == null ? null : ClosedTabNode.fileOf(key);
				if (file == null) {
					continue;
				}
				keys.add(key);
				names.add(file.getFullPath().toString());
				if (o instanceof TabNode t) {
					refs.add(t.getEditorReference());
				}
			}
			if (keys.isEmpty() && folders.isEmpty()) {
				return null;
			}
			String shown = names.size() > 8 ? String.join("\n", names.subList(0, 8)) + "\n... +" + (names.size() - 8)
					: String.join("\n", names);
			var shell = VTView.getTreeViewer().getTree().getShell();
			boolean yes = new org.eclipse.jface.dialogs.MessageDialog(shell, "Delete script files", null,
					(folders.isEmpty() ? "" : "Delete " + folders.size() + " folder(s) and ")
							+ (folders.isEmpty() ? "Delete " : "") + keys.size()
							+ " script file(s)? They are kept in a recovery folder for "
							+ com.abapblog.verticaltabs.workspace.ScriptTrash.KEEP_DAYS
							+ " days (view menu: Restore deleted scripts).\n\n" + shown,
					org.eclipse.jface.dialogs.MessageDialog.WARNING, new String[] { "Delete", "Cancel" }, 1).open() == 0;
			if (!yes) {
				return null;
			}
			deleteFiles(keys, refs, shell);
			for (String id : folders) {
				if (model().hasFolder(id) && !hasScripts(id)) {
					DiskSyncUi.sync(() -> deleteTree(id)); // the empty directories go with it
				}
			}
			TreeContentProvider.getNodesFactory().syncStructure();
			TreeContentProvider.refreshTree();
			return null;
		}
	}

	/** Brings deleted scripts back from the recovery folder. */
	public static class RestoreDeleted extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			var shell = VTView.getTreeViewer().getTree().getShell();
			var entries = com.abapblog.verticaltabs.workspace.ScriptTrash.list();
			if (entries.isEmpty()) {
				org.eclipse.jface.dialogs.MessageDialog.openInformation(shell, "Restore deleted scripts",
						"No deleted scripts are kept.");
				return null;
			}
			var dialog = new org.eclipse.ui.dialogs.ListSelectionDialog(shell, entries,
					org.eclipse.jface.viewers.ArrayContentProvider.getInstance(),
					new org.eclipse.jface.viewers.LabelProvider() {
						@Override
						public String getText(Object o) {
							return ((com.abapblog.verticaltabs.workspace.ScriptTrash.Entry) o).label();
						}
					}, "Choose scripts to restore to their folders:") {
				@Override
				protected org.eclipse.swt.graphics.Point getInitialSize() {
					return new org.eclipse.swt.graphics.Point(640, 420);
				}
			};
			dialog.setTitle("Restore deleted scripts");
			if (dialog.open() != org.eclipse.jface.window.Window.OK) {
				return null;
			}
			for (Object o : dialog.getResult()) {
				com.abapblog.verticaltabs.workspace.ScriptTrash.restore((com.abapblog.verticaltabs.workspace.ScriptTrash.Entry) o);
			}
			com.abapblog.verticaltabs.tree.ResourceSync.scheduleImport(300);
			return null;
		}
	}

	/** Removes a folder with its (script-less) subfolders, deepest first, so nothing is lifted to the parent. */
	private static boolean deleteTree(String folder) {
		for (Item i : new ArrayList<>(model().childrenOf(folder))) {
			if (i.kind() == WorkspaceModel.Kind.FOLDER) {
				deleteTree(i.id());
			}
		}
		return model().deleteFolder(folder);
	}

	private static boolean hasScripts(String folder) {
		for (Item i : model().childrenOf(folder)) {
			if (i.kind() != WorkspaceModel.Kind.FOLDER || hasScripts(i.id())) {
				return true;
			}
		}
		return false;
	}

	/** Moves the files of the selected folders' scripts (or the selected scripts) into the matching Scripts subfolders. */
	public static class SyncFolderToDisk extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			List<String> keys = new ArrayList<>();
			for (Object o : selection()) {
				if (o instanceof TabNode t) {
					keys.add(t.getKey());
				} else if (o instanceof ClosedTabNode c) {
					keys.add(c.getKey());
				}
			}
			for (var row : selectedFolderRows()) {
				keys.add(row instanceof TabNode t ? t.getKey() : ((ClosedTabNode) row).getKey());
			}
			com.abapblog.verticaltabs.workspace.DiskSync.reconcile(keys, DiskSyncUi::dirty);
			return null;
		}
	}

	/** Hides the selected folders and scripts from the view. Nothing is deleted or closed. */
	public static class Archive extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			model().setArchived(selectedItems(), true);
			return null;
		}
	}

	/** Brings archived folders and scripts back (they are visible while "Show archived" is on). */
	public static class Unarchive extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			model().setArchived(selectedItems(), false);
			return null;
		}
	}

	/** View toggle: list archived folders and scripts, marked "archived". */
	public static class ShowArchived extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) throws org.eclipse.core.commands.ExecutionException {
			boolean show = !org.eclipse.ui.handlers.HandlerUtil.toggleCommandState(event.getCommand());
			com.abapblog.verticaltabs.tree.filters.ArchiveFilter.setShowArchived(show);
			TreeContentProvider.refreshTree();
			return null;
		}
	}

	public static class UndoOrganize extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			DiskSyncUi.sync(() -> model().undo());
			return null;
		}

		@Override
		public boolean isEnabled() {
			return model().canUndo();
		}
	}

	public static class RedoOrganize extends AbstractHandler {
		@Override
		public Object execute(ExecutionEvent event) {
			DiskSyncUi.sync(() -> model().redo());
			return null;
		}

		@Override
		public boolean isEnabled() {
			return model().canRedo();
		}
	}
}
