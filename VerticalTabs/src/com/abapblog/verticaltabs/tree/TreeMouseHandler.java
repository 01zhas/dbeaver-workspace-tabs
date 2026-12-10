package com.abapblog.verticaltabs.tree;

import java.util.Arrays;

import org.eclipse.swt.SWT;
import org.eclipse.swt.events.MouseEvent;
import org.eclipse.swt.events.MouseListener;
import org.eclipse.swt.events.MouseMoveListener;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;

import com.abapblog.verticaltabs.tree.nodes.ITreeNode;

public class TreeMouseHandler implements MouseListener, MouseMoveListener {
	private final RowClickHandler rowClickHandler = new RowClickHandler();
	private final RowMouseMoveOverHandler rowMouseMoveOverHandler = new RowMouseMoveOverHandler();

	@Override
	public void mouseDoubleClick(MouseEvent e) {
		// TODO Auto-generated method stub

	}

	/** Press on one row of a multi-selection: it may start a drag of all of them, so act on release. */
	private MouseEvent deferred;

	@Override
	public void mouseDown(MouseEvent e) {
		deferred = null;
		Tree tree = (Tree) e.getSource();
		TreeItem pressed = tree.getItem(new Point(e.x, e.y));
		if (pressed != null && e.button == 1 && e.count == 1 && (e.stateMask & SWT.MODIFIER_MASK) == 0
				&& tree.getSelectionCount() > 1 && Arrays.asList(tree.getSelection()).contains(pressed)
				&& pressed.getBounds(Columns.getInteger(Columns.NAME)).contains(e.x, e.y)) {
			deferred = e;
			return;
		}
		click(e);
	}

	private void click(MouseEvent e) {
		Tree tree = (Tree) e.widget;
		Point coords = new Point(e.x, e.y);
		TreeItem item = tree.getItem(coords);

		if (item != null) {
			int columns = tree.getColumnCount();
			for (int i = 0; i < columns; i++) {
				if (item.getBounds(i).contains(coords)) {
					rowClickHandler.handleClick(e, (ITreeNode) item.getData(), i);
				}
			}
		}

	}

	@Override
	public void mouseUp(MouseEvent e) {
		MouseEvent press = deferred;
		deferred = null;
		// released where it was pressed: it was a click, not a drag
		if (press != null && Math.abs(e.x - press.x) < 5 && Math.abs(e.y - press.y) < 5) {
			click(press);
		}
	}

	@Override
	public void mouseMove(MouseEvent e) {
		Tree tree = (Tree) e.getSource();
		Point coords = new Point(e.x, e.y);
		TreeItem item = tree.getItem(coords);

		if (item != null) {
			int columns = tree.getColumnCount();
			for (int i = 0; i < columns; i++) {
				if (item.getBounds(i).contains(coords)) {
					rowMouseMoveOverHandler.handleClick(e, (ITreeNode) item.getData(), i);
				}
			}
		}

	}

}
