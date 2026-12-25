package com.abapblog.verticaltabs.workspace;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.WeakHashMap;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.jface.text.IDocument;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IFileEditorInput;
import org.eclipse.ui.IPartListener2;
import org.eclipse.ui.IURIEditorInput;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchPart;
import org.eclipse.ui.IWorkbenchPartReference;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PlatformUI;

/**
 * DBeaver closes a SQL console without asking and drops its text. Here the text of a console that is closed with
 * text in it (not saved as a script) is kept in the same place as deleted scripts, where "Restore deleted scripts"
 * brings it back as a script of the active project.
 */
public final class ConsoleRescue {
	private ConsoleRescue() {
	}

	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm");
	private static final Map<IWorkbenchPart, IDocument> OPEN = new WeakHashMap<>();
	private static boolean installed;

	/** File name of a rescued console: connection and time, safe on every file system. */
	public static String fileName(String connection, LocalDateTime now) {
		String c = connection == null ? "" : connection.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip();
		return ("Console " + (c.isEmpty() ? "" : c + " ") + now.format(WHEN) + ".sql").replace("  ", " ");
	}

	/** Starts watching consoles in all workbench windows. UI thread, once. */
	public static void install() {
		if (installed || !PlatformUI.isWorkbenchRunning()) {
			return;
		}
		installed = true;
		IPartListener2 listener = new IPartListener2() {
			@Override
			public void partOpened(IWorkbenchPartReference ref) {
				if (ref.getPart(false) instanceof IEditorPart e && isConsole(e)) {
					IDocument d = document(e);
					if (d != null) {
						OPEN.put(e, d);
					}
				}
			}

			@Override
			public void partClosed(IWorkbenchPartReference ref) {
				IWorkbenchPart part = ref.getPart(false);
				IDocument d = part == null ? null : OPEN.remove(part);
				if (d == null || !(part instanceof IEditorPart e)) {
					return;
				}
				keep(e, d);
			}
		};
		var wb = PlatformUI.getWorkbench();
		for (IWorkbenchWindow w : wb.getWorkbenchWindows()) {
			hook(w, listener);
		}
		wb.addWindowListener(new org.eclipse.ui.IWindowListener() {
			@Override
			public void windowOpened(IWorkbenchWindow w) {
				hook(w, listener);
			}

			@Override
			public void windowActivated(IWorkbenchWindow w) {
			}

			@Override
			public void windowDeactivated(IWorkbenchWindow w) {
			}

			@Override
			public void windowClosed(IWorkbenchWindow w) {
			}
		});
	}

	private static void hook(IWorkbenchWindow w, IPartListener2 l) {
		w.getPartService().addPartListener(l);
		for (IWorkbenchPage p : w.getPages()) {
			for (var ref : p.getEditorReferences()) {
				l.partOpened(ref);
			}
		}
	}

	private static boolean isConsole(IEditorPart e) {
		try {
			var in = e.getEditorInput();
			return e instanceof org.jkiss.dbeaver.ui.editors.sql.SQLEditor && !(in instanceof IFileEditorInput)
					&& !(in instanceof IURIEditorInput u && "file".equals(u.getURI().getScheme()));
		} catch (LinkageError ex) {
			return false;
		}
	}

	private static IDocument document(IEditorPart e) {
		try {
			return ((org.jkiss.dbeaver.ui.editors.sql.SQLEditor) e).getDocument();
		} catch (LinkageError ex) {
			return null;
		}
	}

	private static void keep(IEditorPart e, IDocument d) {
		try {
			String text = d.get();
			if (text == null || text.isBlank() || e.getEditorInput() instanceof IFileEditorInput) {
				return; // empty, or already saved as a script
			}
			IFolder scripts = DiskSync.scriptsRoot();
			if (scripts == null) {
				return;
			}
			String active = NewScript.activeFolder();
			String project = active == null ? ""
					: String.join("/", DiskSync.diskPath(WorkspaceService.get().model(), active)) + "/";
			String name = fileName(DbeaverBridge.connectionName(e.getEditorInput()), LocalDateTime.now());
			IFile f = ScriptTrash.keepText(project + name, text.getBytes(StandardCharsets.UTF_8));
			if (f == null) {
				com.abapblog.verticaltabs.Activator.getDefault().getLog().warn("Console text could not be kept");
			}
		} catch (LinkageError | RuntimeException ex) {
			// nothing to keep
		}
	}
}
