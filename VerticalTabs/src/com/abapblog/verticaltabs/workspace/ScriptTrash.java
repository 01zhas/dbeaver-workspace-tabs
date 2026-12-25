package com.abapblog.verticaltabs.workspace;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.Path;

/**
 * Deleted scripts are moved to {@code <project>/.dbeaver/deleted-scripts/<time>/<path below Scripts>} and kept for
 * {@value #KEEP_DAYS} days, so "Delete" can be undone. The file moves as a whole, so DBeaver carries its connection along
 * and gives it back on restore.
 */
public final class ScriptTrash {
	public static final int KEEP_DAYS = 30;
	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

	private ScriptTrash() {
	}

	/** A script in the trash and where it came from. */
	public record Entry(IFile file, String stamp, String originalPath) {
		public String label() {
			return originalPath + "   (deleted " + stamp.substring(0, 4) + "-" + stamp.substring(4, 6) + "-"
					+ stamp.substring(6, 8) + " " + stamp.substring(9, 11) + ":" + stamp.substring(11, 13) + ")";
		}
	}

	private static IFolder trashRoot(IFolder scripts, boolean create) throws CoreException {
		IFolder dir = scripts.getProject().getFolder(".dbeaver").getFolder("deleted-scripts");
		if (create && !dir.exists()) {
			mkdirs(dir);
		}
		return dir;
	}

	private static void mkdirs(IFolder f) throws CoreException {
		if (f.exists()) {
			return;
		}
		if (f.getParent() instanceof IFolder p) {
			mkdirs(p);
		}
		f.create(true, true, null);
	}

	/** Moves the script to the trash. {@code stamp} groups the files of one delete. */
	public static boolean trash(IFile file, String stamp) {
		try {
			IFolder scripts = DiskSync.scriptsRoot();
			if (scripts == null || !scripts.getFullPath().isPrefixOf(file.getFullPath())) {
				return false;
			}
			IPath rel = file.getFullPath().removeFirstSegments(scripts.getFullPath().segmentCount());
			IFolder dir = trashRoot(scripts, true).getFolder(stamp);
			for (int i = 0; i < rel.segmentCount() - 1; i++) {
				dir = dir.getFolder(rel.segment(i));
			}
			mkdirs(dir);
			file.move(dir.getFullPath().append(DiskSync.uniqueName(dir, rel.lastSegment())), IResource.KEEP_HISTORY, null);
			return true;
		} catch (CoreException | LinkageError | RuntimeException e) {
			return false;
		}
	}

	/** Keeps text (a closed console) as if the script {@code originalPath} below Scripts had been deleted now. */
	public static IFile keepText(String originalPath, byte[] text) {
		try {
			IFolder scripts = DiskSync.scriptsRoot();
			if (scripts == null) {
				return null;
			}
			IPath rel = new Path(originalPath);
			IFolder dir = trashRoot(scripts, true).getFolder(newStamp());
			for (int i = 0; i < rel.segmentCount() - 1; i++) {
				dir = dir.getFolder(rel.segment(i));
			}
			mkdirs(dir);
			IFile f = dir.getFile(rel.lastSegment());
			f.create(new java.io.ByteArrayInputStream(text), true, null);
			return f;
		} catch (CoreException | LinkageError | RuntimeException e) {
			return null;
		}
	}

	public static String newStamp() {
		return LocalDateTime.now().format(STAMP);
	}

	/** Everything in the trash, newest first. Entries older than the keep time are removed first. */
	public static List<Entry> list() {
		List<Entry> out = new ArrayList<>();
		try {
			IFolder scripts = DiskSync.scriptsRoot();
			if (scripts == null) {
				return out;
			}
			IFolder root = trashRoot(scripts, false);
			if (!root.exists()) {
				return out;
			}
			String oldest = LocalDateTime.now().minusDays(KEEP_DAYS).format(STAMP);
			IResource[] stamps = root.members();
			for (IResource r : stamps) {
				if (r instanceof IFolder f) {
					if (f.getName().compareTo(oldest) < 0) {
						f.delete(true, null);
					} else {
						collect(f, f.getName(), f, out);
					}
				}
			}
		} catch (CoreException | LinkageError | RuntimeException e) {
			// an unreadable trash lists nothing
		}
		out.sort((a, b) -> b.stamp().compareTo(a.stamp()));
		return out;
	}

	private static void collect(IFolder stampDir, String stamp, IContainer dir, List<Entry> out) throws CoreException {
		for (IResource m : dir.members()) {
			if (m instanceof IFile f) {
				out.add(new Entry(f, stamp,
						f.getFullPath().removeFirstSegments(stampDir.getFullPath().segmentCount()).toString()));
			} else if (m instanceof IFolder sub) {
				collect(stampDir, stamp, sub, out);
			}
		}
	}

	/** Moves the script back below Scripts (a free name if taken). Returns the restored file or null. */
	public static IFile restore(Entry e) {
		try {
			IFolder scripts = DiskSync.scriptsRoot();
			if (scripts == null || !e.file().exists()) {
				return null;
			}
			IPath rel = new Path(e.originalPath());
			IFolder dir = scripts;
			for (int i = 0; i < rel.segmentCount() - 1; i++) {
				dir = dir.getFolder(rel.segment(i));
			}
			mkdirs(dir);
			IPath target = dir.getFullPath().append(DiskSync.uniqueName(dir, rel.lastSegment()));
			e.file().move(target, IResource.KEEP_HISTORY, null);
			IFolder stampDir = e.file().getProject().getFolder(".dbeaver").getFolder("deleted-scripts")
					.getFolder(e.stamp());
			removeEmpty(stampDir);
			return scripts.getWorkspace().getRoot().getFile(target);
		} catch (CoreException | LinkageError | RuntimeException ex) {
			try {
				com.abapblog.verticaltabs.Activator.getDefault().getLog().warn("Restore of " + e.originalPath() + " failed: " + ex, ex);
			} catch (RuntimeException | LinkageError logging) {
				// nothing more to do
			}
			return null;
		}
	}

	private static void removeEmpty(IFolder f) throws CoreException {
		if (!f.exists()) {
			return;
		}
		for (IResource m : f.members()) {
			if (m instanceof IFolder sub) {
				removeEmpty(sub);
			}
		}
		if (f.members().length == 0) {
			f.delete(true, null);
		}
	}
}
