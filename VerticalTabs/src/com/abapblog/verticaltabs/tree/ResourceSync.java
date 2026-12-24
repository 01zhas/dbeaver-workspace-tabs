package com.abapblog.verticaltabs.tree;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IResourceChangeEvent;
import org.eclipse.core.resources.IResourceChangeListener;
import org.eclipse.core.resources.IResourceDelta;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IEditorReference;
import org.eclipse.ui.IFileEditorInput;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.part.FileEditorInput;

import com.abapblog.verticaltabs.tree.nodes.NodesFactory;
import com.abapblog.verticaltabs.tree.nodes.TabNode;
import com.abapblog.verticaltabs.workspace.EditorKey;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

/**
 * Follows files that are renamed, moved or deleted. It only observes the workspace.
 * <p>
 * A loaded editor follows its file by itself (DBeaver retargets or closes it). An editor that was restored but never
 * loaded does not: it stays on the old path. Those are replaced (moved file) or closed (deleted file) here. Nothing
 * unsaved can be lost, since an editor that is not loaded holds no text.
 */
public final class ResourceSync implements IResourceChangeListener {

	@Override
	public void resourceChanged(IResourceChangeEvent event) {
		IResourceDelta delta = event.getDelta();
		if (delta == null) {
			return;
		}
		Map<IPath, IFile> changes = new LinkedHashMap<>(); // old path -> new file, or null when deleted
		boolean[] added = { false };
		List<IFile> fresh = new ArrayList<>();
		try {
			delta.accept(d -> {
				IResource r = d.getResource();
				if (r instanceof IProject && d.getKind() == IResourceDelta.CHANGED && (d.getFlags() & IResourceDelta.OPEN) != 0) {
					return false; // a project being closed has not lost its files
				}
				if ((d.getKind() == IResourceDelta.ADDED || d.getKind() == IResourceDelta.REMOVED)
						&& (r instanceof org.eclipse.core.resources.IFolder || r.getName().toLowerCase().endsWith(".sql"))) {
					added[0] = true;
				}
				if (r instanceof IFile f && d.getKind() == IResourceDelta.ADDED && (d.getFlags() & IResourceDelta.MOVED_FROM) == 0
						&& (d.getFlags() & IResourceDelta.COPIED_FROM) == 0) {
					fresh.add(f);
				}
				if (r instanceof IFile && d.getKind() == IResourceDelta.REMOVED) {
					boolean moved = (d.getFlags() & IResourceDelta.MOVED_TO) != 0;
					changes.put(r.getFullPath(),
							moved ? ResourcesPlugin.getWorkspace().getRoot().getFile(d.getMovedToPath()) : null);
				}
				return true;
			});
		} catch (CoreException e) {
			return;
		}
		pairRenames(changes, fresh);
		fresh.forEach(com.abapblog.verticaltabs.workspace.NewScriptFiler::offer);
		if (added[0]) {
			scheduleImport(300);
		}
		Display display = PlatformUI.getWorkbench().getDisplay();
		if (!changes.isEmpty() && !display.isDisposed()) {
			display.asyncExec(() -> apply(changes)); // one pass for the whole operation
		}
	}

	/**
	 * A folder renamed or a file moved outside DBeaver arrives as removed plus added files. Pair them, so the script
	 * keeps its place, pin and alias in the panel and its connection (DBeaver stores that by path and moves it here).
	 */
	private static void pairRenames(Map<IPath, IFile> changes, List<IFile> fresh) {
		List<String> removed = new ArrayList<>();
		for (var e : changes.entrySet()) {
			if (e.getValue() == null && e.getKey().getFileExtension() != null
					&& e.getKey().getFileExtension().equalsIgnoreCase("sql")) {
				removed.add(e.getKey().toString());
			}
		}
		List<String> added = new ArrayList<>();
		for (IFile f : fresh) {
			if ("sql".equalsIgnoreCase(f.getFileExtension())) {
				added.add(f.getFullPath().toString());
			}
		}
		if (removed.isEmpty() || added.isEmpty()) {
			return;
		}
		Map<String, String> pairs = com.abapblog.verticaltabs.workspace.RenamePairing.pair(removed, added);
		pairs.forEach((from, to) -> {
			IFile target = ResourcesPlugin.getWorkspace().getRoot().getFile(new org.eclipse.core.runtime.Path(to));
			changes.put(new org.eclipse.core.runtime.Path(from), target);
			fresh.remove(target);
			moveBinding(from, to);
			followActiveProject(from, to);
		});
	}

	/** New name of the active project when its folder was renamed outside DBeaver; applied after the next import. */
	private static volatile String renamedActive;

	private static void followActiveProject(String from, String to) {
		try {
			var root = com.abapblog.verticaltabs.workspace.DiskSync.scriptsRoot();
			String active = com.abapblog.verticaltabs.workspace.NewScript.activeFolder();
			if (root == null || active == null) {
				return;
			}
			var model = com.abapblog.verticaltabs.workspace.WorkspaceService.get().model();
			int n = root.getFullPath().segmentCount();
			var f = new org.eclipse.core.runtime.Path(from);
			var t = new org.eclipse.core.runtime.Path(to);
			if (f.segmentCount() > n + 1 && t.segmentCount() > n + 1 && root.getFullPath().isPrefixOf(f)
					&& root.getFullPath().isPrefixOf(t) && f.segment(n).equals(
							com.abapblog.verticaltabs.workspace.DiskSync.diskName(model.pathOf(active).get(0)))
					&& !f.segment(n).equals(t.segment(n))) {
				renamedActive = t.segment(n);
			}
		} catch (LinkageError | RuntimeException e) {
			// not DBeaver: nothing to follow
		}
	}

	private static void moveBinding(String from, String to) {
		try {
			var project = org.jkiss.dbeaver.runtime.DBWorkbench.getPlatform().getWorkspace().getActiveProject();
			if (project != null) {
				project.moveResourceProperties(new org.eclipse.core.runtime.Path(from).removeFirstSegments(1).toString(),
						new org.eclipse.core.runtime.Path(to).removeFirstSegments(1).toString());
			}
		} catch (LinkageError | RuntimeException e) {
			// no DBeaver, or no binding to move
		}
	}

	private static boolean importQueued;

	/** Lists scripts and folders that appeared in Scripts in the panel (debounced; edits the panel only). */
	public static void scheduleImport(int delayMs) {
		if (!PlatformUI.isWorkbenchRunning()) {
			return;
		}
		Display display = PlatformUI.getWorkbench().getDisplay();
		display.asyncExec(() -> {
			if (importQueued || display.isDisposed()) {
				return;
			}
			importQueued = true;
			display.timerExec(delayMs, () -> {
				importQueued = false;
				if (!PlatformUI.isWorkbenchRunning() || PlatformUI.getWorkbench().isClosing()) {
					return;
				}
				int n = com.abapblog.verticaltabs.workspace.DiskSync
						.importFromDisk(com.abapblog.verticaltabs.handlers.DiskSyncUi::open);
				String renamed = renamedActive;
				if (renamed != null) {
					renamedActive = null;
					var m = WorkspaceService.get().model();
					for (var i : m.childrenOf(com.abapblog.verticaltabs.workspace.WorkspaceModel.ROOT)) {
						if (i.kind() == com.abapblog.verticaltabs.workspace.WorkspaceModel.Kind.FOLDER
								&& com.abapblog.verticaltabs.workspace.DiskSync.diskName(m.folder(i.id()).name())
										.equals(renamed)) {
							com.abapblog.verticaltabs.workspace.NewScript.setActiveFolder(i.id());
						}
					}
				}
				NodesFactory nodes = TreeContentProvider.getNodesFactory();
				if (n > 0 && nodes != null) {
					nodes.syncStructure();
					TreeContentProvider.refreshTree();
				}
			});
		});
	}

	private static void apply(Map<IPath, IFile> changes) {
		if (!PlatformUI.isWorkbenchRunning() || PlatformUI.getWorkbench().isClosing()) {
			return;
		}
		WorkspaceService ws = WorkspaceService.get();
		NodesFactory nodes = TreeContentProvider.getNodesFactory();
		Map<String, String> renames = new LinkedHashMap<>();
		List<String> deleted = new ArrayList<>();
		changes.forEach((path, target) -> {
			for (String split : new String[] { "", EditorKey.SPLIT }) {
				String key = EditorKey.FILE + path + split;
				if (ws.model().tab(key) == null && (nodes == null || nodes.getTabNodeByKey(key) == null)) {
					continue;
				}
				if (target == null) {
					deleted.add(key);
				} else {
					renames.put(key, EditorKey.FILE + target.getFullPath() + split);
				}
			}
		});
		// Folder, order, alias and pin move with the file, before any new editor looks them up.
		ws.rekeyAll(renames);
		if (nodes != null) {
			renames.forEach((from, to) -> nodes.move(from, to));
		}
		replaceUnloadedEditors(changes);
		if (nodes != null) {
			for (TabNode node : new ArrayList<>(nodes.getTabNodes().values())) {
				IFile file = node.fileOf();
				if (file == null || !changes.containsKey(file.getFullPath()) || !node.isClosed()) {
					continue;
				}
				IFile target = changes.get(file.getFullPath());
				if (target == null) { // a pinned tab of a deleted file
					nodes.remove(node);
				} else { // a pinned, closed tab: it reopens the file where it is now
					node.movedTo(target);
				}
			}
		}
		for (String key : deleted) {
			TabNode node = nodes == null ? null : nodes.getTabNodeByKey(key);
			if (node == null) { // an editor still open on it (unsaved text) keeps its entry until it closes
				ws.model().forgetTab(key);
			}
		}
		if (nodes != null) {
			nodes.syncStructure();
			TreeContentProvider.refreshTree();
		}
	}

	private static void replaceUnloadedEditors(Map<IPath, IFile> changes) {
		for (IWorkbenchWindow window : PlatformUI.getWorkbench().getWorkbenchWindows()) {
			for (IWorkbenchPage page : window.getPages()) {
				List<IEditorReference> stale = new ArrayList<>();
				List<IEditorInput> inputs = new ArrayList<>();
				List<String> ids = new ArrayList<>();
				for (IEditorReference ref : page.getEditorReferences()) {
					if (ref.getPart(false) != null) {
						continue;
					}
					try {
						if (ref.getEditorInput() instanceof IFileEditorInput input
								&& changes.containsKey(input.getFile().getFullPath())) {
							IFile target = changes.get(input.getFile().getFullPath());
							stale.add(ref);
							if (target != null) {
								inputs.add(new FileEditorInput(target));
								ids.add(ref.getId());
							}
						}
					} catch (PartInitException e) {
						// an input that cannot be restored is left to the workbench
					}
				}
				if (stale.isEmpty()) {
					continue;
				}
				try {
					if (!inputs.isEmpty()) { // -1: open without loading or activating any of them
						IEditorReference[] opened = page.openEditors(inputs.toArray(IEditorInput[]::new),
								ids.toArray(String[]::new), null, IWorkbenchPage.MATCH_INPUT, -1);
						NodesFactory nodes = TreeContentProvider.getNodesFactory();
						if (nodes != null) {
							for (IEditorReference ref : opened) {
								nodes.addEditorReferenceToNodesAndGroups(ref);
							}
						}
					}
				} catch (Exception e) {
					e.printStackTrace();
					continue; // keep the old tabs rather than lose them
				}
				page.closeEditors(stale.toArray(IEditorReference[]::new), false);
				NodesFactory nodes = TreeContentProvider.getNodesFactory();
				if (nodes != null) {
					for (IEditorReference ref : stale) {
						TabNode node = nodes.getTabNodes().get(ref);
						if (node != null) {
							nodes.remove(node);
						}
					}
				}
			}
		}
	}
}
