package com.abapblog.verticaltabs.workspace;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.WorkspaceJob;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IFileEditorInput;
import org.eclipse.ui.PartInitException;

import com.abapblog.verticaltabs.tree.nodes.TabNode;

/**
 * Renames scripts. Saved files are renamed with the Eclipse resource API
 * ({@link IFile#move}) in a background workspace job, so open editors keep their
 * document, undo history, cursor and connection; the folder assignment follows
 * through the stable key. Editors without a file (consoles) get a persistent
 * display alias instead. Nothing is saved, closed or reopened on the way.
 */
public final class RenameService {
	private static final String ILLEGAL = "/\\:*?\"<>|\u0000";

	private RenameService() {
	}

	/** Why a file name cannot be used, or null. */
	public static String problem(String name) {
		if (name == null || name.isBlank()) {
			return "The name is empty.";
		}
		if (name.equals(".") || name.equals("..") || name.endsWith(".") || name.endsWith(" ")) {
			return "The name is not valid.";
		}
		for (char c : ILLEGAL.toCharArray()) {
			if (name.indexOf(c) >= 0) {
				return "The name must not contain / \\ : * ? \" < > |";
			}
		}
		return name.length() > 200 ? "The name is too long." : null;
	}

	/** Name the file gets: the typed name plus the old extension if none was typed. */
	public static String targetFileName(String oldFileName, String typed) {
		String name = typed.strip();
		int dot = oldFileName.lastIndexOf('.');
		// A typed extension is a dot and up to five letters/digits at the end ("y.txt"); "Report v1.2" or "my.report" are names.
		if (dot > 0 && !name.matches("(?s).*\\.[A-Za-z][A-Za-z0-9]{0,4}")) {
			return name + oldFileName.substring(dot);
		}
		return name;
	}

	/** Entry point from the inline editor. UI thread. */
	public static void rename(TabNode node, String typed) {
		String name = typed == null ? "" : typed.strip();
		if (name.isEmpty() || name.equals(node.getTitle()) || name.equals("*" + node.getTitle())) {
			return;
		}
		IFile file = fileOf(node);
		if (file == null) {
			node.setManualTitle(name);
			return;
		}
		String target = targetFileName(file.getName(), name);
		String problem = problem(target);
		if (problem == null && target.equals(file.getName())) {
			node.setManualTitle(null); // same file name: only drop a stale alias
			return;
		}
		if (problem == null && file.getParent().findMember(target) != null) {
			problem = "A file named \"" + target + "\" already exists in this folder.";
		}
		if (problem != null) {
			MessageDialog.openError(Display.getDefault().getActiveShell(), "Rename script", problem);
			return;
		}
		if (node.isDirtyEditor()) {
			// Moving the file under an editor with unsaved text makes Eclipse reload the document from disk
			// and the unsaved SQL is gone (verified in DBeaver). So: show the new name now, rename the file on save.
			node.setManualTitle(name);
			WorkspaceService.get().setPendingRename(node.getKey(), target);
			return;
		}
		move(node, file, target);
	}

	/** Rename of a script row without editor: the file is moved; the row follows through the resource sync. */
	public static void renameClosed(IFile file, String typed) {
		String name = typed == null ? "" : typed.strip();
		if (name.isEmpty() || name.equals(file.getName())) {
			return;
		}
		String target = targetFileName(file.getName(), name);
		String problem = problem(target);
		if (problem == null && target.equals(file.getName())) {
			return;
		}
		if (problem == null && file.getParent().findMember(target) != null) {
			problem = "A file named \"" + target + "\" already exists in this folder.";
		}
		if (problem != null) {
			MessageDialog.openError(Display.getDefault().getActiveShell(), "Rename script", problem);
			return;
		}
		IPath newPath = file.getParent().getFullPath().append(target);
		WorkspaceJob job = new WorkspaceJob("Rename script") {
			@Override
			public IStatus runInWorkspace(IProgressMonitor monitor) throws CoreException {
				file.move(newPath, IResource.KEEP_HISTORY, monitor);
				return Status.OK_STATUS;
			}
		};
		job.setUser(false);
		job.schedule();
	}

	/** Called when an editor became clean (saved): performs a rename that was waiting for it. */
	public static void runPending(TabNode node) {
		String target = WorkspaceService.get().takePendingRename(node.getKey());
		IFile file = fileOf(node);
		if (target == null || file == null || node.isDirtyEditor()) {
			return;
		}
		if (file.getParent().findMember(target) != null) {
			MessageDialog.openError(Display.getDefault().getActiveShell(), "Rename script",
					"The script was saved, but a file named \"" + target + "\" already exists in its folder, so the file keeps its name \""
							+ file.getName() + "\" and the new name stays as a display name.");
			return;
		}
		move(node, file, target);
	}

	private static void move(TabNode node, IFile file, String target) {
		IPath newPath = file.getParent().getFullPath().append(target);
		org.eclipse.jface.text.ITextSelection selection = selectionOf(node);
		WorkspaceJob job = new WorkspaceJob("Rename script") {
			@Override
			public IStatus runInWorkspace(IProgressMonitor monitor) throws CoreException {
				file.move(newPath, IResource.KEEP_HISTORY, monitor);
				return Status.OK_STATUS;
			}
		};
		job.addJobChangeListener(new org.eclipse.core.runtime.jobs.JobChangeAdapter() {
			@Override
			public void done(org.eclipse.core.runtime.jobs.IJobChangeEvent event) {
				Display.getDefault().asyncExec(() -> {
					if (!event.getResult().isOK()) {
						MessageDialog.openError(Display.getDefault().getActiveShell(), "Rename script",
								"The script could not be renamed: " + event.getResult().getMessage());
					} else {
						node.setManualTitle(null); // the real name replaces any alias
						restoreSelection(node, selection);
					}
				});
			}
		});
		job.setUser(false);
		job.schedule();
	}

	private static org.eclipse.jface.text.ITextSelection selectionOf(TabNode node) {
		try {
			if (node.getEditorReference().getPart(false) instanceof org.eclipse.ui.texteditor.ITextEditor te
					&& te.getSelectionProvider().getSelection() instanceof org.eclipse.jface.text.ITextSelection s) {
				return s;
			}
		} catch (RuntimeException e) {
			// no selection to keep
		}
		return null;
	}

	/** The editor switches to the new file input; put the caret back where the user had it. */
	private static void restoreSelection(TabNode node, org.eclipse.jface.text.ITextSelection s) {
		if (s == null) {
			return;
		}
		Display.getDefault().timerExec(250, () -> {
			try {
				if (node.getEditorReference().getPart(false) instanceof org.eclipse.ui.texteditor.ITextEditor te) {
					te.selectAndReveal(s.getOffset(), s.getLength());
				}
			} catch (RuntimeException e) {
				// editor closed meanwhile
			}
		});
	}

	private static IFile fileOf(TabNode node) {
		try {
			if (node.getEditorReference().getEditorInput() instanceof IFileEditorInput f && f.getFile().isAccessible()) {
				return f.getFile();
			}
		} catch (PartInitException e) {
			// no input: treat as non-file
		}
		return null;
	}
}
