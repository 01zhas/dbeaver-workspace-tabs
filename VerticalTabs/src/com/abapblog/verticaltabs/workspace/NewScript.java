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

		static void open(org.jkiss.dbeaver.model.DBPDataSourceContainer ds, String folder) throws Exception {
			var ctx = new org.jkiss.dbeaver.ui.editors.sql.handlers.SQLNavigatorContext(ds, null);
			var file = org.jkiss.dbeaver.ui.editors.sql.handlers.SQLEditorHandlerOpenEditor.openNewEditor(ctx,
					StructuredSelection.EMPTY);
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
