package com.abapblog.verticaltabs.handlers;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.Path;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IFileEditorInput;
import org.eclipse.ui.IURIEditorInput;
import org.eclipse.ui.handlers.HandlerUtil;

import com.abapblog.verticaltabs.workspace.DiskSync;
import com.abapblog.verticaltabs.workspace.NewScript;
import com.abapblog.verticaltabs.workspace.NewScriptFiler;
import com.abapblog.verticaltabs.workspace.RenameService;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

/**
 * Ctrl+S in a SQL console (bound in the SQL editor context, the same chord as DBeaver's own Save). A console has no file: DBeaver asks "save as a new script?" and names it "Script (2)" in
 * the connection's folder, or, when "do not ask again" was ticked with No, does nothing and the text is gone on close.
 * Here the console always asks for a name and files the script in the active project; DBeaver's own "save as new
 * script" keeps the text and the connection. Cancel keeps the console untouched. Every other editor saves as usual.
 */
public class SaveConsole extends AbstractHandler {
	@Override
	public Object execute(ExecutionEvent event) throws ExecutionException {
		IEditorPart editor = HandlerUtil.getActiveEditor(event);
		if (editor == null) {
			return null;
		}
		try {
			if (isConsole(editor)) {
				saveConsole(HandlerUtil.getActiveShell(event), editor);
				return null;
			}
		} catch (LinkageError e) {
			// no DBeaver: plain save below
		}
		editor.getSite().getPage().saveEditor(editor, false);
		return null;
	}

	private static boolean hooked;

	/**
	 * File > Save and Save All run DBeaver's own editor action, which a plug-in cannot replace (the chord can be
	 * rebound, the menu cannot). Before it runs, a console is saved here under a name the user gives; the editor is
	 * a script by then and DBeaver's own prompt has nothing left to ask. Cancel leaves DBeaver's prompt to answer.
	 */
	public static void installMenuHooks() {
		if (hooked || !org.eclipse.ui.PlatformUI.isWorkbenchRunning()) {
			return;
		}
		hooked = true;
		var commands = org.eclipse.ui.PlatformUI.getWorkbench().getService(org.eclipse.ui.commands.ICommandService.class);
		commands.addExecutionListener(new org.eclipse.core.commands.IExecutionListener() {
			@Override
			public void preExecute(String commandId, ExecutionEvent event) {
				try {
					if ("org.eclipse.ui.file.save".equals(commandId)) {
						IEditorPart e = HandlerUtil.getActiveEditor(event);
						if (e != null && isConsole(e)) {
							saveConsole(HandlerUtil.getActiveShell(event), e);
						}
					} else if ("org.eclipse.ui.file.saveAll".equals(commandId)) {
						var page = org.eclipse.ui.PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
						for (var ref : page == null ? new org.eclipse.ui.IEditorReference[0] : page.getEditorReferences()) {
							IEditorPart e = ref.getEditor(false);
							if (e != null && e.isDirty() && isConsole(e)) {
								saveConsole(HandlerUtil.getActiveShell(event), e);
							}
						}
					}
				} catch (LinkageError | ExecutionException | RuntimeException ex) {
					com.abapblog.verticaltabs.Activator.getDefault().getLog().warn("Save console hook: " + ex);
				}
			}

			@Override
			public void postExecuteSuccess(String commandId, Object returnValue) {
			}

			@Override
			public void postExecuteFailure(String commandId, org.eclipse.core.commands.ExecutionException exception) {
			}

			@Override
			public void notHandled(String commandId, org.eclipse.core.commands.NotHandledException exception) {
			}
		});
	}

	/** A SQL editor on something that is not a file: DBeaver's console. */
	static boolean isConsole(IEditorPart editor) {
		var in = editor.getEditorInput();
		if (!(editor instanceof org.jkiss.dbeaver.ui.editors.sql.SQLEditor) || in instanceof IFileEditorInput) {
			return false;
		}
		return !(in instanceof IURIEditorInput u && "file".equals(u.getURI().getScheme()));
	}

	/** Why a console cannot be saved under this name in that folder, or null. */
	public static String problem(IFolder dir, String typed) {
		String name = typed == null ? "" : typed.strip();
		String p = RenameService.problem(name);
		if (p == null && DiskSync.isWindowsReserved(name)) {
			p = "Windows reserves this name (CON, AUX, NUL, COM1...). Choose another.";
		}
		if (p == null && dir != null && dir.exists() && dir.findMember(fileName(name)) != null) {
			p = "A script with this name already exists in the project.";
		}
		return p;
	}

	/** File name of a typed script name: ".sql" is added unless typed. */
	public static String fileName(String typed) {
		String name = typed.strip();
		return name.toLowerCase().endsWith(".sql") ? name : name + ".sql";
	}

	private static void saveConsole(Shell shell, IEditorPart editor) throws ExecutionException {
		var sql = (org.jkiss.dbeaver.ui.editors.sql.SQLEditor) editor;
		if (sql.getDocument() == null || sql.getDocument().get().isBlank()) {
			return; // nothing to keep
		}
		WorkspaceService ws = WorkspaceService.get();
		String folder = NewScript.requireFolder(shell, null);
		IFolder root = DiskSync.scriptsRoot();
		if (folder == null || root == null) {
			return; // no project chosen: the console stays as it is
		}
		String projectName = ws.model().pathString(folder);
		IFolder dir = root;
		for (String seg : DiskSync.diskPath(ws.model(), folder)) {
			dir = dir.getFolder(new Path(DiskSync.diskName(seg)));
		}
		IFolder target = dir;
		var ask = new InputDialog(shell, "Save console as script",
				"Name of the script (project \"" + projectName + "\"):", "", name -> problem(target, name));
		if (ask.open() != Window.OK) {
			return; // cancelled: the console and its text stay
		}
		String name = fileName(ask.getValue());
		try {
			NewScriptFiler.ownCreation();
			sql.saveAsNewScript(); // DBeaver: new script with the text and the connection, the editor switches to it
			if (!(editor.getEditorInput() instanceof IFileEditorInput in)) {
				throw new ExecutionException("The console was not saved as a script");
			}
			IFile file = in.getFile();
			NullProgressMonitor pm = new NullProgressMonitor();
			createDirs(target, pm);
			if (target.findMember(name) == null || !target.findMember(name).equals(file)) {
				file.move(target.getFullPath().append(name), IResource.KEEP_HISTORY, pm);
			}
			if (editor.isDirty()) {
				editor.getSite().getPage().saveEditor(editor, false);
			}
		} catch (org.eclipse.core.runtime.CoreException e) {
			throw new ExecutionException("Save console failed: " + e.getMessage(), e);
		}
	}

	private static void createDirs(IFolder f, NullProgressMonitor pm) throws org.eclipse.core.runtime.CoreException {
		if (f.exists()) {
			return;
		}
		if (f.getParent() instanceof IFolder p) {
			createDirs(p, pm);
		}
		f.create(true, true, pm);
	}
}
