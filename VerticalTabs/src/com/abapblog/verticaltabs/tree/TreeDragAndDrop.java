package com.abapblog.verticaltabs.tree;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jface.util.LocalSelectionTransfer;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.dnd.DND;
import org.eclipse.swt.dnd.DragSourceEvent;
import org.eclipse.swt.dnd.DragSourceListener;
import org.eclipse.swt.dnd.DropTargetEvent;
import org.eclipse.swt.dnd.DropTargetListener;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.TreeItem;

import com.abapblog.verticaltabs.tree.nodes.GroupNode;
import com.abapblog.verticaltabs.tree.nodes.ITreeNode;
import com.abapblog.verticaltabs.tree.nodes.TabNode;
import com.abapblog.verticaltabs.workspace.WorkspaceModel;
import com.abapblog.verticaltabs.workspace.WorkspaceModel.Item;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

/**
 * Drag and drop of tabs and folders. A plain drag moves; no modifier key is
 * needed. Dropping on a folder's middle puts the items inside; dropping on the
 * upper or lower part of a row inserts before or after it. All rules (cycles,
 * unknown targets) are enforced by {@link WorkspaceModel#move}.
 */
public class TreeDragAndDrop implements DragSourceListener, DropTargetListener {
	private final TreeViewer viewer;
	private final LocalSelectionTransfer transfer = LocalSelectionTransfer.getTransfer();

	/** Where a drop would land. */
	public record Target(String container, int index, int feedback) {
	}

	public TreeDragAndDrop(TreeViewer viewer) {
		this.viewer = viewer;
		Transfer[] types = { transfer };
		viewer.addDragSupport(DND.DROP_MOVE, types, this);
		viewer.addDropSupport(DND.DROP_MOVE, types, this);
	}

	private boolean manualMode() {
		return TreeContentProvider.getInvisibleRoot() == TreeContentProvider.getManualRoot();
	}

	// ------------------------------------------------------------------ drag

	@Override
	public void dragStart(DragSourceEvent event) {
		event.doit = manualMode() && !viewer.getSelection().isEmpty() && !items().isEmpty()
				&& !WorkspaceService.get().isSearching();
	}

	@Override
	public void dragSetData(DragSourceEvent event) {
		transfer.setSelection(viewer.getSelection());
		event.data = "workspace-tabs";
	}

	@Override
	public void dragFinished(DragSourceEvent event) {
		transfer.setSelection(null);
	}

	private List<Item> items() {
		List<Item> items = new ArrayList<>();
		if (viewer.getSelection() instanceof IStructuredSelection sel) {
			for (Object o : sel) {
				Item i = itemOf(o);
				if (i != null) {
					items.add(i);
				}
			}
		}
		return items;
	}

	static Item itemOf(Object o) {
		if (o instanceof TabNode t) {
			return Item.tab(t.getKey());
		}
		if (o instanceof com.abapblog.verticaltabs.tree.nodes.ClosedTabNode c) {
			return Item.tab(c.getKey());
		}
		if (o instanceof GroupNode g) {
			return Item.folder(g.getFolderId());
		}
		return null;
	}

	// ------------------------------------------------------------------ drop

	@Override
	public void dragEnter(DropTargetEvent event) {
		event.detail = manualMode() ? DND.DROP_MOVE : DND.DROP_NONE;
	}

	@Override
	public void dragOver(DropTargetEvent event) {
		Target t = target(event);
		if (t == null || !valid(t)) {
			event.detail = DND.DROP_NONE;
			event.feedback = DND.FEEDBACK_NONE;
			return;
		}
		event.detail = DND.DROP_MOVE;
		event.feedback = DND.FEEDBACK_SCROLL | DND.FEEDBACK_EXPAND | t.feedback();
	}

	@Override
	public void drop(DropTargetEvent event) {
		Target t = target(event);
		if (t == null || !valid(t)) {
			return;
		}
		com.abapblog.verticaltabs.handlers.DiskSyncUi.sync(
				() -> WorkspaceService.get().model().move(items(), t.container(), t.index()));
	}

	private boolean valid(Target t) {
		return manualMode() && !WorkspaceService.get().isSearching()
				&& WorkspaceService.get().model().moveProblem(items(), t.container()) == null;
	}

	/** Computes the landing spot from the pointer position, or null if there is none. */
	Target target(DropTargetEvent event) {
		WorkspaceModel model = WorkspaceService.get().model();
		if (!(event.item instanceof TreeItem item)) {
			return new Target(WorkspaceModel.ROOT, -1, DND.FEEDBACK_NONE); // empty area: end of the root
		}
		Object data = item.getData();
		Item targetItem = itemOf(data);
		if (targetItem == null) {
			return null;
		}
		Rectangle b = item.getBounds();
		int y = viewer.getTree().toControl(event.x, event.y).y;
		double rel = b.height == 0 ? 0.5 : (double) (y - b.y) / b.height;
		boolean folder = targetItem.kind() == WorkspaceModel.Kind.FOLDER;
		String container = model.containerOf(targetItem);
		if (container == null) {
			return null;
		}
		int index = model.indexOf(targetItem);
		if (folder && rel >= 0.25 && rel <= 0.75) {
			return new Target(targetItem.id(), -1, DND.FEEDBACK_SELECT);
		}
		if (rel < 0.5) {
			return new Target(container, index, DND.FEEDBACK_INSERT_BEFORE);
		}
		return new Target(container, index + 1, DND.FEEDBACK_INSERT_AFTER);
	}

	@Override
	public void dragOperationChanged(DropTargetEvent event) {
	}

	@Override
	public void dragLeave(DropTargetEvent event) {
	}

	@Override
	public void dropAccept(DropTargetEvent event) {
	}
}
