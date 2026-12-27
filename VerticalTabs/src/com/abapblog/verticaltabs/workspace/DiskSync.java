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

	private static volatile boolean enabled = System.getenv("WORKSPACETABS_NODISKSYNC") == null;

	/** Integration tests that change the panel model directly (not through a user action) switch the mirror off. */
	public static void setEnabled(boolean on) {
		enabled = on;
	}

	/** True while a file move started from the panel is still running. */
	public static boolean busy() {
		return pending.get() > 0;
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

	private static final java.util.regex.Pattern WINDOWS_RESERVED = java.util.regex.Pattern
			.compile("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?");

	/** True for CON, AUX, COM1 ... : Windows reserves them with any extension. */
	public static boolean isWindowsReserved(String name) {
		return WINDOWS_RESERVED.matcher(name.strip()).matches();
	}

	/** A folder name usable as a directory name on Windows, macOS and Linux. */
	public static String diskName(String name) {
		String n = name.replaceAll("[\\\\/:*?\"<>|\\u0000-\\u001f]", "_").trim();
		while (n.endsWith(".")) { // Windows drops trailing dots and spaces
			n = n.substring(0, n.length() - 1).trim();
		}
		if (n.isEmpty() || n.equals(".") || n.equals("..")) {
			return "_";
		}
		return WINDOWS_RESERVED.matcher(n).matches() ? "_" + n : n;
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
		if (!enabled || root == null || !root.exists() || pending.get() > 0) {
			return 0; // a move started from the panel is still running: reading the disk now would undo it
		}
		WorkspaceModel m = WorkspaceService.get().model();
		if (!migrated() && migrateLegacyFolders(m, isOpen)) {
			return 0; // the files are being moved to match the panel; the next pass reads the result
		}
		int[] added = { 0 };
		try {
			seen.clear();
			walk(m, root, WorkspaceModel.ROOT, isOpen, added, 0);
			added[0] += pruneGhosts(m, root);
		} catch (CoreException e) {
			// a folder that cannot be read is skipped
		}
		return added[0];
	}

	private static final String MIGRATED = "mirrorMigrated";

	private static org.eclipse.core.runtime.preferences.IEclipsePreferences prefs() {
		return org.eclipse.core.runtime.preferences.InstanceScope.INSTANCE.getNode("com.abapblog.verticaltabs");
	}

	private static boolean migrated() {
		return prefs().getBoolean(MIGRATED, false);
	}

	/** Test hook: the next import behaves like the first one after an update from a version with virtual folders. */
	public static void forgetMigration() {
		prefs().remove(MIGRATED);
	}

	/**
	 * Versions before the Scripts mirror kept panel folders virtual: the files all sat in Scripts. The first import
	 * after such an update would read that as "the disk wins" and pull every script out of its folder. Once, the
	 * files are moved to match the panel instead (never overwriting, scripts with unsaved text stay and are reported).
	 * Returns true when files were queued.
	 */
	private static boolean migrateLegacyFolders(WorkspaceModel m, Predicate<String> isOpen) {
		prefs().putBoolean(MIGRATED, true);
		try {
			prefs().flush();
		} catch (org.osgi.service.prefs.BackingStoreException e) {
			// done again at the next start, which moves nothing new
		}
		IFolder root = scriptsRoot();
		List<String> keys = new ArrayList<>();
		for (String key : m.tabKeys()) {
			IFile file = fileOf(key);
			var t = m.tab(key);
			if (file == null || t == null || WorkspaceModel.ROOT.equals(t.container()) || !file.exists()
					|| !root.getFullPath().isPrefixOf(file.getFullPath())) {
				continue;
			}
			String want = String.join("/", diskPath(m, t.container()));
			String have = root.getFullPath().segmentCount() >= file.getFullPath().segmentCount() - 1 ? ""
					: file.getFullPath().removeFirstSegments(root.getFullPath().segmentCount()).removeLastSegments(1).toString();
			if (!want.equals(have)) {
				keys.add(key);
			}
		}
		if (keys.isEmpty()) {
			return false;
		}
		reconcile(keys, com.abapblog.verticaltabs.handlers.DiskSyncUi::dirty);
		return true;
	}

	/** Moves started from the panel that have not finished. */
	private static final java.util.concurrent.atomic.AtomicInteger pending = new java.util.concurrent.atomic.AtomicInteger();
	/** Panel folders that were found on disk by the last pass or an earlier one. */
	private static final Set<String> seen = new LinkedHashSet<>();
	private static final Set<String> everSeen = new LinkedHashSet<>();

	/**
	 * Drops panel folders that were on disk and are gone now (deleted or renamed outside the panel) when nothing is in
	 * them. Folders that were never on disk (older versions, not yet mirrored) are left alone.
	 */
	private static int pruneGhosts(WorkspaceModel m, IFolder root) {
		everSeen.addAll(seen);
		int n = 0;
		for (String id : new ArrayList<>(everSeen)) {
			if (!m.hasFolder(id)) {
				everSeen.remove(id);
			} else if (!seen.contains(id) && emptyTree(m, id) && m.deleteFolder(id)) {
				everSeen.remove(id);
				n++;
			}
		}
		return n;
	}

	private static boolean emptyTree(WorkspaceModel m, String folder) {
		for (WorkspaceModel.Item i : m.childrenOf(folder)) {
			if (i.kind() != WorkspaceModel.Kind.FOLDER || !emptyTree(m, i.id())) {
				return false;
			}
		}
		return true;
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
					id = m.createFolder(parent, sub.getName()); // empty folders too: the panel mirrors the disk
					added[0]++;
				}
				seen.add(id);
				walk(m, sub, id, isOpen, added, depth + 1);
			} else if (member instanceof IFile file && file.getName().toLowerCase().endsWith(".sql")) {
				String key = EditorKey.FILE + file.getFullPath();
				WorkspaceModel.TabInfo t = m.tab(key);
				if (t == null) {
					toMove.add(WorkspaceModel.Item.tab(key));
					if (!isOpen.test(key)) {
						closed.add(key);
					}
				} else if (!parent.equals(t.container())) {
					toMove.add(WorkspaceModel.Item.tab(key)); // the file's place on disk wins
				}
			}
		}
		if (!toMove.isEmpty()) {
			m.move(toMove, parent, -1);
			for (var item : toMove) {
				WorkspaceModel.TabInfo t = m.tab(item.id());
				if (t != null && !parent.equals(t.container())) {
					added[0]--; // a move the model refused (for example into an archived folder) is not counted
				}
			}
			for (String key : closed) {
				m.setClosed(key, true);
			}
			added[0] += toMove.size();
		}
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
		Set<String> foldersBefore = folderPaths(m);
		T result = change.get();
		Map<String, String> after = snapshot(m);
		Set<String> foldersAfter = folderPaths(m);
		mirrorFolders(foldersBefore, foldersAfter);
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

	/** Disk paths (below Scripts, "/" separated) of all panel folders. */
	private static Set<String> folderPaths(WorkspaceModel m) {
		Set<String> s = new LinkedHashSet<>();
		for (WorkspaceModel.Folder f : m.folders()) {
			s.add(String.join("/", diskPath(m, f.id())));
		}
		return s;
	}

	/** A folder made in the panel is made on disk; one that left the panel is removed from disk when it is empty. */
	private static void mirrorFolders(Set<String> before, Set<String> after) {
		IFolder root = scriptsRoot();
		if (!enabled || root == null || before.equals(after)) {
			return;
		}
		try {
			for (String p : after) {
				if (!before.contains(p) && !p.isEmpty()) {
					mkdirs(root, root.getFolder(new Path(p)));
				}
			}
		} catch (CoreException e) {
			// the panel keeps the folder; the next pass tells
		}
		Set<IContainer> gone = new LinkedHashSet<>();
		for (String p : before) {
			if (!after.contains(p) && !p.isEmpty()) {
				gone.add(root.getFolder(new Path(p)));
			}
		}
		cleanup(root, gone);
	}

	private static void mkdirs(IFolder root, IFolder f) throws CoreException {
		if (f.exists() || f.equals(root)) {
			return;
		}
		if (f.getParent() instanceof IFolder pf) {
			mkdirs(root, pf);
		}
		f.create(true, true, null);
	}

	/** The name, or "name (2).sql" and so on when the folder already has it: a move never overwrites. */
	static String uniqueName(IContainer dir, String name) {
		if (dir.findMember(name) == null) {
			return name;
		}
		int dot = name.lastIndexOf('.');
		String base = dot > 0 ? name.substring(0, dot) : name;
		String ext = dot > 0 ? name.substring(dot) : "";
		for (int i = 2;; i++) {
			String n = base + " (" + i + ")" + ext;
			if (dir.findMember(n) == null) {
				return n;
			}
		}
	}

	/** Moves the files of the given scripts into the directories their panel folders stand for. */
	public static void reconcile(List<String> keys, Predicate<String> isDirty) {
		IFolder root = scriptsRoot();
		if (!enabled || root == null || keys.isEmpty()) {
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
					String name = uniqueName(target, file.getName());
					sources.add(file.getParent());
					file.move(target.getFullPath().append(name), IResource.KEEP_HISTORY, monitor);
				}
				cleanup(root, sources);
				return Status.OK_STATUS;
			}
		};
		job.setUser(false);
		pending.incrementAndGet();
		job.addJobChangeListener(new org.eclipse.core.runtime.jobs.JobChangeAdapter() {
			@Override
			public void done(org.eclipse.core.runtime.jobs.IJobChangeEvent event) {
				pending.decrementAndGet();
				com.abapblog.verticaltabs.tree.ResourceSync.scheduleImport(1500); // after DBeaver rebinds the moved scripts
				if (!skipped.isEmpty() && org.eclipse.ui.PlatformUI.isWorkbenchRunning()) {
					Display d = org.eclipse.ui.PlatformUI.getWorkbench().getDisplay();
					d.asyncExec(() -> MessageDialog.openInformation(d.getActiveShell(), "Scripts not moved on disk",
							"These scripts cannot be moved now, so they go back to the folder their file is in:\n\n"
									+ String.join("\n", skipped.subList(0, Math.min(10, skipped.size())))
									+ "\n\nSave the script (unsaved text), or make the name free, then move it again."));
				}
			}
		});
		job.schedule();
	}
}
