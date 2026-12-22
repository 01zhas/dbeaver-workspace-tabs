package com.abapblog.verticaltabs.tree;

import org.eclipse.jface.viewers.CellEditor;
import org.eclipse.jface.viewers.EditingSupport;
import org.eclipse.jface.viewers.TextCellEditor;
import org.eclipse.jface.viewers.TreeViewer;

import com.abapblog.verticaltabs.tree.nodes.GroupNode;
import com.abapblog.verticaltabs.tree.nodes.ITreeNode;
import com.abapblog.verticaltabs.tree.nodes.TabNode;
import com.abapblog.verticaltabs.views.VTView;
import com.abapblog.verticaltabs.workspace.RenameService;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

/**
 * Inline rename in the tree itself (no dialog). Editing starts only on request
 * (double click on a script, F2, menu), never on plain selection. Enter commits,
 * Escape cancels, and the whole name is selected on entry (TextCellEditor).
 */
public class CellEditingSupport extends EditingSupport {
	private static ITreeNode nodeSelectedForEditing = null;
	private final TreeViewer viewer;

	public CellEditingSupport(TreeViewer viewer) {
		super(viewer);
		this.viewer = viewer;
	}

	@Override
	protected CellEditor getCellEditor(Object element) {
		return new TextCellEditor(viewer.getTree());
	}

	@Override
	protected boolean canEdit(Object element) {
		return element.equals(nodeSelectedForEditing);
	}

	@Override
	protected Object getValue(Object element) {
		String title = ((ITreeNode) element).getTitle();
		return title.startsWith("*") ? title.substring(1) : title; // the dirty marker is not part of the name
	}

	@Override
	protected void setValue(Object element, Object value) {
		String text = value == null ? "" : value.toString();
		if (element instanceof TabNode tab) {
			RenameService.rename(tab, text);
		} else if (element instanceof com.abapblog.verticaltabs.tree.nodes.ClosedTabNode closed) {
			RenameService.renameClosed(closed.getFile(), text);
		} else if (element instanceof GroupNode group) {
			com.abapblog.verticaltabs.handlers.DiskSyncUi
					.sync(() -> WorkspaceService.get().model().renameFolder(group.getFolderId(), text));
		}
		nodeSelectedForEditing = null;
		TreeContentProvider.refreshNode((ITreeNode) element);
	}

	/** Starts inline editing of a script or folder name. */
	public static void setSelectedNodeNameEditable(ITreeNode node) {
		if (node == null || !(node instanceof TabNode || node instanceof GroupNode
				|| node instanceof com.abapblog.verticaltabs.tree.nodes.ClosedTabNode)) {
			return;
		}
		nodeSelectedForEditing = node;
		VTView.getTreeViewer().editElement(node, Columns.getInteger(Columns.NAME));
		nodeSelectedForEditing = null; // Escape must not leave the cell editable
	}
}
