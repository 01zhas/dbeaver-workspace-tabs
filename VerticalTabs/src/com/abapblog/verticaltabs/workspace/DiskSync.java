package com.abapblog.verticaltabs.workspace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IResourceVisitor;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.resources.WorkspaceJob;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Path;
import org.eclipse.core.runtime.Status;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Display;

/**
 * Keeps panel folders and DBeaver's Scripts folder in step. A panel folder is a subfolder of Scripts with the same
 * name path.
 *
 * <ul>
 * <li>{@link #importFromDisk}: subfolders and scripts that exist on disk appear in the panel. It only edits the
 * panel, never a file, and never overrides a script that already sits in a panel folder.</li>
 * <li>{@link #syncAfter}: a user action in the panel (move, rename or delete a folder, undo) moves the files of the
 * scripts whose folder path changed. Files are moved one by one (not by renaming the directory): DBeaver keeps a
 * script's connection when the script itself is moved, but loses it when a whole folder is renamed (#20). A file
 * is never overwritten: if the name is taken, or the script has unsaved text, it stays where it is and the user is
 * told.</li>
 * </ul>
 * Nothing is moved at startup.
 */
public final class DiskSync {
	private DiskSync() {
	}

	/** The Scripts folder of the active DBeaver project, or null (no DBeaver, no project, no Scripts folder yet). */
	public static IFolder scriptsRoot() {
		try {
			return Impl.root();
		} catch (LinkageError | RuntimeException | CoreException e) {
			return null;
		}
	}

	private static final class Impl {
		static IFolder root() throws CoreException {
			var project = org.jkiss.dbeaver.runtime.DBWorkbench.getPlatform().getWorkspace().getActiveProject();
			return project == null ? null : org.jkiss.dbeaver.ui.editors.sql.SQLEditorUtils.getScriptsFolder(project, false);
		}
	}

	/** A folder name usable as a directory name. */
	public static String diskName(String name) {
		String n = name.replaceAll("[\\\\/:*?\"<>|\\u0000]", "_").trim();
		return n.isEmpty() || n.equals(".") || n.equals("..") ? "_" : n;
	}

	/** Path below Scripts that mirrors a panel folder; empty for the top level. */
	public static List<String> diskPath(WorkspaceModel m, String folderId) {
		List<String> p = new ArrayList<>();
		for (String n : m.pathOf(folderId)) {
			p.add(diskName(n));
		}
		return p;
	}

	private static IFile fileOf(String key) {
		if (key == null || !key.startsWith(EditorKey.FILE) || key.endsWith(EditorKey.SPLIT)) {
			return null;
		}
		IPath path = new Path(key.substring(EditorKey.FILE.length()));
		return path.segmentCount() < 2 ? null : ResourcesPlugin.getWorkspace().getRoot().getFile(path);
	}

	// ------------------------------------------------------------ disk -> panel

	/**
	 * Lists Scripts subfolders as panel folders and their scripts in them. UI thread. {@code isOpen} tells whether a
	 * script has an editor (the others are listed as closed rows).
	 */
	public static int importFromDisk(Predicate<String> isOpen) {
		IFolder root = scriptsRoot();
		if (root == null || !root.exists()) {
			return 0;
		}
		WorkspaceModel m = WorkspaceService.get().model();
		int[] added = { 0 };
		try {
			walk(m, root, WorkspaceModel.ROOT, isOpen, added, 0);
		} catch (CoreException e) {
			// a folder that cannot be read is skipped
		}
		return added[0];
	}

	private static void walk(WorkspaceModel m, IFolder dir, String parent, Predicate<String> isOpen, int[] added,
			int depth) throws CoreException {
		if (depth > 8) {
			return;
		}
		List<WorkspaceModel.Item> toMove = new ArrayList<>();
		List<String> closed = new ArrayList<>();
		for (IResource member : dir.members()) {
			if (member.getName().startsWith(".")) {
				continue;
			}
			if (member instanceof IFolder sub) {
				String id = folderFor(m, parent, sub.getName());
				if (id == null) {
					if (!hasNewScripts(m, sub, 0)) {
						continue; // empty, or its scripts already sit in other panel folders: no phantom folder
					}
					id = m.createFolder(parent, sub.getName());
					added[0]++;
				}
				walk(m, sub, id, isOpen, added, depth + 1);
			} else if (member instanceof IFile file && !WorkspaceModel.ROOT.equals(parent)
					&& file.getName().toLowerCase().endsWith(".sql")) {
				String key = EditorKey.FILE + file.getFullPath();
				WorkspaceModel.TabInfo t = m.tab(key);
				if (t == null) {
					toMove.add(WorkspaceModel.Item.tab(key));
					if (!isOpen.test(key)) {
						closed.add(key);
					}
				} else if (WorkspaceModel.ROOT.equals(t.container()) && !t.pinned()) {
					toMove.add(WorkspaceModel.Item.tab(key));
				}
			}
		}
		if (!toMove.isEmpty()) {
			m.move(toMove, parent, -1);
			for (String key : closed) {
				m.setClosed(key, true);
			}
			added[0] += toMove.size();
		}
	}

	private static boolean hasNewScripts(WorkspaceModel m, IFolder dir, int depth) throws CoreException {
		if (depth > 8) {
			return false;
		}
		for (IResource member : dir.members()) {
			if (member.getName().startsWith(".")) {
				continue;
			}
			if (member instanceof IFolder sub) {
				if (hasNewScripts(m, sub, depth + 1)) {
					return true;
				}
			} else if (member instanceof IFile file && file.getName().toLowerCase().endsWith(".sql")) {
				WorkspaceModel.TabInfo t = m.tab(EditorKey.FILE + file.getFullPath());
				if (t == null || (WorkspaceModel.ROOT.equals(t.container()) && !t.pinned())) {
					return true;
				}
			}
		}
		return false;
	}

	private static String folderFor(WorkspaceModel m, String parent, String diskName) {
		for (WorkspaceModel.Item i : m.childrenOf(parent)) {
			if (i.kind() == WorkspaceModel.Kind.FOLDER && diskName(m.folder(i.id()).name()).equals(diskName)) {
				return i.id();
			}
		}
		return null;
	}

	// ------------------------------------------------------------ panel -> disk

	/**
	 * Removes folders left empty, never anything else. Delayed on purpose: DBeaver moves a script's connection binding
	 * after the move, and deleting the old folder first made it lose the binding (seen in the integration test).
	 */
	private static void cleanup(IFolder root, Set<IContainer> sources) {
		if (sources.isEmpty()) {
			return;
		}
		WorkspaceJob clean = new WorkspaceJob("Remove empty script folders") {
			@Override
			public IStatus runInWorkspace(IProgressMonitor monitor) throws CoreException {
				for (IContainer c : sources) {
					IContainer cur = c;
					while (cur instanceof IFolder f && !f.equals(root) && root.getFullPath().isPrefixOf(f.getFullPath())
							&& f.exists() && f.members().length == 0) {
						IContainer parent = f.getParent();
						f.delete(false, monitor);
						cur = parent;
					}
				}
				return Status.OK_STATUS;
			}
		};
		clean.setUser(false);
		clean.schedule(5000);
	}

	/** Folder path of every tab with a file under Scripts, as a string; "" for the top level. */
	private static Map<String, String> snapshot(WorkspaceModel m) {
		Map<String, String> s = new LinkedHashMap<>();
		for (String key : m.tabKeys()) {
			if (fileOf(key) != null) {
				s.put(key, String.join("/", diskPath(m, m.tab(key).container())));
			}
		}
		return s;
	}

	/**
	 * Runs a model change made by the user, then moves the files of the scripts whose folder path changed.
	 * {@code isDirty} tells whether a script has unsaved text. Returns what the change returned.
	 */
	public static <T> T syncAfter(java.util.function.Supplier<T> change, Predicate<String> isDirty) {
		WorkspaceModel m = WorkspaceService.get().model();
		Map<String, String> before = snapshot(m);
		T result = change.get();
		Map<String, String> after = snapshot(m);
		List<String> changed = new ArrayList<>();
		for (var e : after.entrySet()) {
			String old = before.get(e.getKey());
			if (old != null && !old.equals(e.getValue())) {
				changed.add(e.getKey());
			}
		}
		reconcile(changed, isDirty);
		return result;
	}

	/** Moves the files of the given scripts into the directories their panel folders stand for. */
	public static void reconcile(List<String> keys, Predicate<String> isDirty) {
		IFolder root = scriptsRoot();
		if (root == null || keys.isEmpty()) {
			return;
		}
		WorkspaceModel m = WorkspaceService.get().model();
		List<String[]> plan = new ArrayList<>(); // key, target dir (project relative path below Scripts)
		List<String> unsaved = new ArrayList<>();
		for (String key : keys) {
			var info = m.tab(key);
			IFile file = fileOf(key);
			if (info == null || file == null || !root.getFullPath().isPrefixOf(file.getFullPath())) {
				continue; // not a script of this Scripts folder
			}
			if (isDirty.test(key)) {
				unsaved.add(file.getName());
				continue;
			}
			plan.add(new String[] { key, String.join("/", diskPath(m, info.container())) });
		}
		if (plan.isEmpty() && unsaved.isEmpty()) {
			return;
		}
		List<String> skipped = new ArrayList<>(unsaved.stream().map(n -> n + " (unsaved text)").toList());
		WorkspaceJob job = new WorkspaceJob("Move scripts to match folders") {
			@Override
			public IStatus runInWorkspace(IProgressMonitor monitor) throws CoreException {
				Set<IContainer> sources = new LinkedHashSet<>();
				for (String[] p : plan) {
					IFile file = fileOf(p[0]);
					if (file == null || !file.exists()) {
						continue;
					}
					IContainer target = root;
					for (String seg : p[1].isEmpty() ? new String[0] : p[1].split("/")) {
						IFolder next = target.getFolder(new Path(seg));
						if (!next.exists()) {
							next.create(true, true, monitor);
						}
						target = next;
					}
					if (target.equals(file.getParent())) {
						continue;
					}
					if (target.findMember(file.getName()) != null) {
						skipped.add(file.getName() + " (name taken in " + target.getName() + ")");
						continue;
					}
					sources.add(file.getParent());
					file.move(target.getFullPath().append(file.getName()), IResource.KEEP_HISTORY, monitor);
				}
				cleanup(root, sources);
				return Status.OK_STATUS;
			}
		};
		job.setUser(false);
		job.addJobChangeListener(new org.eclipse.core.runtime.jobs.JobChangeAdapter() {
			@Override
			public void done(org.eclipse.core.runtime.jobs.IJobChangeEvent event) {
				if (!skipped.isEmpty() && org.eclipse.ui.PlatformUI.isWorkbenchRunning()) {
					Display d = org.eclipse.ui.PlatformUI.getWorkbench().getDisplay();
					d.asyncExec(() -> MessageDialog.openInformation(d.getActiveShell(), "Scripts not moved on disk",
							"These scripts moved in the panel but their files stay where they are:\n\n"
									+ String.join("\n", skipped.subList(0, Math.min(10, skipped.size())))
									+ "\n\nA name already exists in the target folder, or the script has unsaved text."
									+ " Save or rename it, then use \"Move files to match folders\" on the folder."));
				}
			}
		});
		job.schedule();
	}
}
