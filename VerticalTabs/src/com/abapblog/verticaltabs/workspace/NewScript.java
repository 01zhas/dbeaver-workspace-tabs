package com.abapblog.verticaltabs.workspace;

import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.swt.widgets.Shell;

/**
 * "New script": lets the user pick a connection with DBeaver's own connection
 * dialog, creates the script with DBeaver's own command code and files its tab
 * under {@code folder}. Optional DBeaver integration like {@link DbeaverBridge}:
 * without DBeaver the plug-in still loads and this does nothing.
 */
public final class NewScript {
	private NewScript() {
	}

	/** Creates a script for a chosen connection; returns the new tab key, or null if cancelled or unavailable. */
	public static String create(Shell shell, String folder) {
		try {
			return Impl.create(shell, folder);
		} catch (LinkageError e) {
			return null;
		} catch (Exception e) {
			com.abapblog.verticaltabs.Activator.getDefault().getLog()
					.error("New script failed: " + e, e);
			return null;
		}
	}

	private static final class Impl {
		static String create(Shell shell, String folder) throws Exception {
			var project = org.jkiss.dbeaver.runtime.DBWorkbench.getPlatform().getWorkspace().getActiveProject();
			if (project == null) {
				return null;
			}
			var dialog = new org.jkiss.dbeaver.ui.navigator.dialogs.SelectDataSourceDialog(shell, project, null);
			// "None" returns OK without a connection: a script with no connection
			if (dialog.open() != org.eclipse.jface.window.Window.OK) {
				return null;
			}
			var ctx = new org.jkiss.dbeaver.ui.editors.sql.handlers.SQLNavigatorContext(dialog.getDataSource(), null);
			var file = org.jkiss.dbeaver.ui.editors.sql.handlers.SQLEditorHandlerOpenEditor.openNewEditor(ctx,
					StructuredSelection.EMPTY);
			if (file == null) {
				return null;
			}
			String key = EditorKey.FILE + file.getFullPath().toString();
			WorkspaceModel m = WorkspaceService.get().model();
			m.ensureTab(key);
			if (folder != null && !WorkspaceModel.ROOT.equals(folder) && m.hasFolder(folder)) {
				m.move(java.util.List.of(WorkspaceModel.Item.tab(key)), folder, -1);
				m.setExpanded(folder, true);
			}
			return key;
		}
	}
}
