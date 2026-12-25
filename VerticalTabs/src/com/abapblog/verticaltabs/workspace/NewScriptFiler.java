package com.abapblog.verticaltabs.workspace;

import java.util.List;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.WorkspaceJob;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Path;
import org.eclipse.core.runtime.Status;

import com.abapblog.verticaltabs.preferences.PreferenceConstants;

/**
 * One rule for where a new script lives: in the active project. DBeaver puts a script made by its own "New script"
 * in the connection's folder (or in the Scripts root); such a script, new and open in an editor, is moved into the
 * active project, also when DBeaver created it with text (generated SQL). The file is moved as a whole, so DBeaver
 * keeps its connection. Scripts added from outside with no editor on them are never moved.
 * Without an active project the script stays where DBeaver put it.
 */
public final class NewScriptFiler {
	private NewScriptFiler() {
	}

	private static volatile long ownUntil;

	/** The panel is about to create a script in a folder the user chose: that choice stays. */
	public static void ownCreation() {
		ownUntil = System.currentTimeMillis() + 5000;
	}

	/** True when a script that appeared at this path should be moved, and where. Pure decision, no side effects. */
	public static String targetDir(String scriptsRoot, String filePath, long length, String activeProjectPath,
			boolean enabled) {
		if (!enabled || activeProjectPath == null || !filePath.startsWith(scriptsRoot + "/")) {
			return null;
		}
		String dir = filePath.substring(0, filePath.lastIndexOf('/'));
		String target = scriptsRoot + "/" + activeProjectPath;
		return dir.equals(target) || dir.startsWith(target + "/") ? null : target;
	}

	/** True when an editor of the workbench is open on the file (DBeaver opens a script it creates at once). */
	private static boolean hasEditor(IFile file) {
		if (!org.eclipse.ui.PlatformUI.isWorkbenchRunning()) {
			return false;
		}
		boolean[] found = { false };
		org.eclipse.swt.widgets.Display d = org.eclipse.ui.PlatformUI.getWorkbench().getDisplay();
		d.syncExec(() -> {
			for (var w : org.eclipse.ui.PlatformUI.getWorkbench().getWorkbenchWindows()) {
				for (var p : w.getPages()) {
					for (var ref : p.getEditorReferences()) {
						try {
							if (ref.getEditorInput() instanceof org.eclipse.ui.IFileEditorInput in
									&& in.getFile().equals(file)) {
								found[0] = true;
							}
						} catch (org.eclipse.ui.PartInitException e) {
							// not loaded: not ours
						}
					}
				}
			}
		});
		return found[0];
	}

	/** Called for a file that appeared (not moved in). Schedules the move when the rule says so. */
	public static void offer(IFile file) {
		try {
			IFolder root = DiskSync.scriptsRoot();
			if (System.currentTimeMillis() < ownUntil) {
				return;
			}
			if (root == null || !file.getName().toLowerCase().endsWith(".sql")) {
				return;
			}
			WorkspaceService ws = WorkspaceService.get();
			String active = NewScript.activeFolder();
			String activePath = active == null ? null : String.join("/", DiskSync.diskPath(ws.model(), active));
			boolean enabled = com.abapblog.verticaltabs.Activator.getDefault().getPreferenceStore()
					.getBoolean(PreferenceConstants.FILE_NEW_SCRIPTS);
			long length = file.getLocation() == null ? -1 : file.getLocation().toFile().length();
			String target = targetDir(root.getFullPath().toString(), file.getFullPath().toString(), length, activePath,
					enabled);
			if (target == null) {
				return;
			}
			new WorkspaceJob("File new script in the active project") {
				@Override
				public IStatus runInWorkspace(IProgressMonitor monitor) throws CoreException {
					if (!file.exists() || !hasEditor(file)) {
						// nobody opened it (a file added from outside): it stays
						return Status.OK_STATUS;
					}
					IFolder dir = root;
					for (String seg : activePath.split("/")) {
						dir = dir.getFolder(new Path(DiskSync.diskName(seg)));
						if (!dir.exists()) {
							dir.create(true, true, monitor);
						}
					}
					String name = DiskSync.uniqueName(dir, file.getName());
					file.move(dir.getFullPath().append(name), IResource.KEEP_HISTORY, monitor);
					return Status.OK_STATUS;
				}
			}.schedule(1500);
		} catch (LinkageError | RuntimeException e) {
			// no DBeaver, or no Scripts folder: nothing to do
		}
	}

}
