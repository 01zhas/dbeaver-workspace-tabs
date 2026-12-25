package com.abapblog.verticaltabs.workspace;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.swt.widgets.Shell;

/**
 * "New script": creates a DBeaver SQL script and files its tab under a folder.
 * The connection is the most common one in that folder, else the one of the
 * active editor, else the user picks it in DBeaver's own connection dialog.
 * Optional DBeaver integration like {@link DbeaverBridge}: without DBeaver the
 * plug-in still loads and this does nothing.
 */
public final class NewScript {
	private NewScript() {
	}

	/** The folder last activated as the current project; new scripts without a selected folder go there. */
	private static String activeFolder;

	public static void setActiveFolder(String folderId) {
		activeFolder = folderId;
		WorkspaceService ws = WorkspaceService.get();
		if (ws != null && folderId != null && ws.model().hasFolder(folderId)) {
			prefs().put(ACTIVE_KEY, String.join("/", ws.model().pathOf(folderId)));
			try {
				prefs().flush(); // survive a killed DBeaver
			} catch (org.osgi.service.prefs.BackingStoreException e) {
				// kept in memory, saved at shutdown
			}
		}
		listeners.forEach(Runnable::run);
	}

	private static final String ACTIVE_KEY = "activeProject";
	private static final java.util.List<Runnable> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

	public static void addActiveListener(Runnable r) {
		listeners.add(r);
	}

	public static void removeActiveListener(Runnable r) {
		listeners.remove(r);
	}

	private static org.eclipse.core.runtime.preferences.IEclipsePreferences prefs() {
		return org.eclipse.core.runtime.preferences.InstanceScope.INSTANCE.getNode("com.abapblog.verticaltabs");
	}

	/** Folder id of the active project: the one chosen last, also from an earlier session; null when none. */
	public static String activeFolder() {
		WorkspaceModel m = WorkspaceService.get().model();
		if (activeFolder != null && m.hasFolder(activeFolder)) {
			String path = String.join("/", m.pathOf(activeFolder));
			if (!path.equals(prefs().get(ACTIVE_KEY, null))) {
				prefs().put(ACTIVE_KEY, path); // the project was renamed in the panel: remember the new name
			}
			return activeFolder;
		}
		String saved = prefs().get(ACTIVE_KEY, null);
		if (saved == null) {
			// nobody chose a project yet: the one whose scripts are open is the one being worked in
			String implicit = busiestProject(m);
			if (implicit != null) {
				setActiveFolder(implicit);
				return implicit;
			}
		}
		if (saved != null) {
			String parent = WorkspaceModel.ROOT;
			for (String name : saved.split("/")) {
				String next = null;
				for (WorkspaceModel.Item i : m.childrenOf(parent)) {
					if (i.kind() == WorkspaceModel.Kind.FOLDER && m.folder(i.id()).name().equals(name)) {
						next = i.id();
					}
				}
				if (next == null) {
					return null;
				}
				parent = next;
			}
			activeFolder = parent;
			return parent;
		}
		return null;
	}

	/** Top-level, not archived folder with the most open scripts (first in panel order on a tie); null if none. */
	static String busiestProject(WorkspaceModel m) {
		String best = null;
		int bestCount = 0;
		for (WorkspaceModel.Item i : m.childrenOf(WorkspaceModel.ROOT)) {
			if (i.kind() != WorkspaceModel.Kind.FOLDER || m.folder(i.id()).archived()) {
				continue;
			}
			int n = m.countTabs(i.id(), k -> m.tab(k) != null && !m.tab(k).closed());
			if (n > bestCount) {
				best = i.id();
				bestCount = n;
			}
		}
		return best;
	}

	/**
	 * A script always lives in a folder. A real folder is used as is; otherwise the active one; otherwise the user
	 * picks a folder or names a new one. Null when cancelled.
	 */
	public static String requireFolder(Shell shell, String folder) {
		WorkspaceModel m = WorkspaceService.get().model();
		if (folder != null && !WorkspaceModel.ROOT.equals(folder) && m.hasFolder(folder)) {
			return folder;
		}
		String active = activeFolder();
		if (active != null && !m.folder(active).archived()) {
			return active;
		}
		List<WorkspaceModel.Folder> existing = new ArrayList<>();
		for (WorkspaceModel.Folder f : m.folders()) {
			if (!f.archived()) {
				existing.add(f);
			}
		}
		if (!existing.isEmpty()) {
			var dialog = new org.eclipse.ui.dialogs.ElementListSelectionDialog(shell,
					new org.eclipse.jface.viewers.LabelProvider() {
						@Override
						public String getText(Object o) {
							return o instanceof WorkspaceModel.Folder f ? m.pathString(f.id()) : "New folder...";
						}
					});
			List<Object> options = new ArrayList<>(existing);
			options.add("New folder...");
			dialog.setElements(options.toArray());
			dialog.setTitle("New script");
			dialog.setMessage("A script belongs to a folder. Choose one:");
			dialog.setMultipleSelection(false);
			if (dialog.open() != org.eclipse.jface.window.Window.OK) {
				return null;
			}
			if (dialog.getFirstResult() instanceof WorkspaceModel.Folder f) {
				return f.id();
			}
		}
		var ask = new org.eclipse.jface.dialogs.InputDialog(shell, "New folder", "Folder (project) name:", "",
				name -> RenameService.problem(name));
		if (ask.open() != org.eclipse.jface.window.Window.OK) {
			return null;
		}
		String same = m.siblingWithSameDiskName(WorkspaceModel.ROOT, ask.getValue(), null);
		return same != null ? same : m.createFolder(WorkspaceModel.ROOT, ask.getValue()); // the user named an existing project
	}

	/** A folder name usable as a directory name. */
	static String diskName(String name) {
		return DiskSync.diskName(name);
	}

	public static String diskNameForTest(String name) {
		return diskName(name);
	}

	/** A connection with the number of scripts in the folder that use it. */
	public record Choice(String id, String name, int count) {
	}

	/** Connections used by scripts in the folder (and its subfolders), most used first. */
	public static List<Choice> choices(String folder) {
		try {
			return Impl.choices(WorkspaceService.get().model(), folder);
		} catch (LinkageError | RuntimeException e) {
			return List.of();
		}
	}

	/** Pure counting step: connection ids of the folder's file tabs, most common first, ties by name. */
	static List<Choice> rank(Map<String, Choice> byId) {
		List<Choice> list = new ArrayList<>(byId.values());
		list.sort(Comparator.comparingInt(Choice::count).reversed().thenComparing(c -> c.name().toLowerCase()));
		return list;
	}

	/** Script with the given connection; null id asks: most common in folder, else current, else the dialog. */
	public static void create(Shell shell, String folder, String connectionId) {
		try {
			folder = requireFolder(shell, folder);
			if (folder == null) {
				return;
			}
			Impl.create(shell, folder, connectionId);
		} catch (LinkageError e) {
			// no DBeaver
		} catch (Exception e) {
			com.abapblog.verticaltabs.Activator.getDefault().getLog().error("New script failed: " + e, e);
		}
	}

	/** Always shows DBeaver's connection dialog. */
	public static void createWithDialog(Shell shell, String folder) {
		try {
			folder = requireFolder(shell, folder);
			if (folder == null) {
				return;
			}
			Impl.createWithDialog(shell, folder);
		} catch (LinkageError e) {
			// no DBeaver
		} catch (Exception e) {
			com.abapblog.verticaltabs.Activator.getDefault().getLog().error("New script failed: " + e, e);
		}
	}

	private static final class Impl {
		static org.jkiss.dbeaver.model.app.DBPProject project() {
			return org.jkiss.dbeaver.runtime.DBWorkbench.getPlatform().getWorkspace().getActiveProject();
		}

		static List<Choice> choices(WorkspaceModel m, String folder) {
			Map<String, Choice> byId = new LinkedHashMap<>();
			collect(m, folder == null ? WorkspaceModel.ROOT : folder, byId, 0);
			return rank(byId);
		}

		private static void collect(WorkspaceModel m, String container, Map<String, Choice> byId, int depth) {
			for (WorkspaceModel.Item item : m.childrenOf(container)) {
				if (item.kind() == WorkspaceModel.Kind.FOLDER) {
					if (depth < 8) {
						collect(m, item.id(), byId, depth + 1);
					}
				} else if (item.id().startsWith(EditorKey.FILE)) {
					var file = org.eclipse.core.resources.ResourcesPlugin.getWorkspace().getRoot()
							.getFile(new org.eclipse.core.runtime.Path(item.id().substring(EditorKey.FILE.length())));
					var ds = org.jkiss.dbeaver.ui.editors.EditorUtils.getFileDataSource(file);
					if (ds != null) {
						byId.merge(ds.getId(), new Choice(ds.getId(), ds.getName(), 1),
								(a, b) -> new Choice(a.id(), a.name(), a.count() + 1));
					}
				}
			}
		}

		static org.jkiss.dbeaver.model.DBPDataSourceContainer current() {
			var win = org.eclipse.ui.PlatformUI.getWorkbench().getActiveWorkbenchWindow();
			var page = win == null ? null : win.getActivePage();
			var editor = page == null ? null : page.getActiveEditor();
			return editor == null ? null : org.jkiss.dbeaver.ui.editors.EditorUtils.getInputDataSource(editor.getEditorInput());
		}

		static void create(Shell shell, String folder, String connectionId) throws Exception {
			org.jkiss.dbeaver.model.DBPDataSourceContainer ds = null;
			if (connectionId != null) {
				ds = project().getDataSourceRegistry().getDataSource(connectionId);
			} else {
				List<Choice> top = choices(WorkspaceService.get().model(), folder);
				if (!top.isEmpty()) {
					ds = project().getDataSourceRegistry().getDataSource(top.get(0).id());
				}
				if (ds == null) {
					ds = current();
				}
				if (ds == null) {
					createWithDialog(shell, folder);
					return;
				}
			}
			open(ds, folder);
		}

		static void createWithDialog(Shell shell, String folder) throws Exception {
			var project = project();
			if (project == null) {
				return;
			}
			var dialog = new org.jkiss.dbeaver.ui.navigator.dialogs.SelectDataSourceDialog(shell, project, null);
			// "None" returns OK without a connection: a script with no connection
			if (dialog.open() != org.eclipse.jface.window.Window.OK) {
				return;
			}
			open(dialog.getDataSource(), folder);
		}

		/** The folder under DBeaver's Scripts folder that mirrors the panel folder, created when missing. */
		static org.eclipse.jface.viewers.ISelection diskFolder(String folder) throws Exception {
			var project = project();
			if (project == null || folder == null || WorkspaceModel.ROOT.equals(folder)) {
				return StructuredSelection.EMPTY;
			}
			org.eclipse.core.resources.IFolder dir = org.jkiss.dbeaver.ui.editors.sql.SQLEditorUtils
					.getScriptsFolder(project, true);
			for (String name : WorkspaceService.get().model().pathOf(folder)) {
				dir = dir.getFolder(diskName(name));
				if (!dir.exists()) {
					dir.create(true, true, null);
				}
			}
			return new StructuredSelection(dir);
		}

		static void open(org.jkiss.dbeaver.model.DBPDataSourceContainer ds, String folder) throws Exception {
			NewScriptFiler.ownCreation();
			var ctx = new org.jkiss.dbeaver.ui.editors.sql.handlers.SQLNavigatorContext(ds, null);
			var file = org.jkiss.dbeaver.ui.editors.sql.handlers.SQLEditorHandlerOpenEditor.openNewEditor(ctx,
					diskFolder(folder));
			if (file == null) {
				return;
			}
			String key = EditorKey.FILE + file.getFullPath().toString();
			WorkspaceModel m = WorkspaceService.get().model();
			m.ensureTab(key);
			if (folder != null && !WorkspaceModel.ROOT.equals(folder) && m.hasFolder(folder)) {
				m.move(java.util.List.of(WorkspaceModel.Item.tab(key)), folder, -1);
				m.setExpanded(folder, true);
			}
		}
	}
}
