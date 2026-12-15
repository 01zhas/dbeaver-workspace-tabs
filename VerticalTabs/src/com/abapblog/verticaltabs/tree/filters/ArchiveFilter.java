package com.abapblog.verticaltabs.tree.filters;

import org.eclipse.jface.viewers.Viewer;
import org.eclipse.jface.viewers.ViewerFilter;

import com.abapblog.verticaltabs.tree.nodes.GroupNode;
import com.abapblog.verticaltabs.tree.nodes.TabNode;
import com.abapblog.verticaltabs.workspace.WorkspaceModel;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

/**
 * Hides archived folders (with everything inside) and archived scripts, unless
 * "Show archived" is on. View state only: the toggle is not persisted.
 */
public class ArchiveFilter extends ViewerFilter {
	private static boolean showArchived;

	public static boolean isShowArchived() {
		return showArchived;
	}

	public static void setShowArchived(boolean show) {
		showArchived = show;
	}

	@Override
	public boolean select(Viewer viewer, Object parentElement, Object element) {
		if (showArchived) {
			return true;
		}
		WorkspaceModel model = WorkspaceService.get().model();
		if (element instanceof GroupNode g) {
			return !model.isArchived(WorkspaceModel.Item.folder(g.getFolderId()));
		}
		if (element instanceof TabNode t) {
			return !model.isArchived(WorkspaceModel.Item.tab(t.getKey()));
		}
		if (element instanceof com.abapblog.verticaltabs.tree.nodes.ClosedTabNode c) {
			return !model.isArchived(WorkspaceModel.Item.tab(c.getKey()));
		}
		return true;
	}
}
