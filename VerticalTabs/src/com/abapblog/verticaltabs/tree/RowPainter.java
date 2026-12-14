package com.abapblog.verticaltabs.tree;

import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.PlatformUI;

import com.abapblog.verticaltabs.tree.nodes.TabNode;
import com.abapblog.verticaltabs.workspace.ConnectionColors;
import com.abapblog.verticaltabs.workspace.ConnectionColors.Palette;

/**
 * Paints a script's row in its DBeaver connection color, like DBeaver's own editor tabs
 * (see {@link ConnectionColors}). Rows without a connection color keep the native look.
 * The selected row keeps the connection color (plus the tab outline) and a hovered row gets the
 * tab's lighter hover variant, instead of the system selection color, which would hide which
 * database the script uses.
 */
public final class RowPainter {
	private final Tree tree;
	private TreeItem hot;
	private CTabFolder editorStack;

	public static void install(Tree tree) {
		new RowPainter(tree);
	}

	private RowPainter(Tree tree) {
		this.tree = tree;
		tree.addListener(SWT.EraseItem, this::erase);
		tree.addListener(SWT.PaintItem, this::accentBar);
		tree.addListener(SWT.MouseMove, e -> setHot(tree.getItem(new Point(e.x, e.y))));
		tree.addListener(SWT.MouseExit, e -> setHot(null));
		tree.addListener(SWT.Dispose, e -> hot = null);
	}

	private void setHot(TreeItem item) {
		if (item == hot) {
			return;
		}
		TreeItem old = hot;
		hot = item;
		redraw(old);
		redraw(item);
	}

	private void redraw(TreeItem item) {
		if (item != null && !item.isDisposed() && item.getData() instanceof TabNode) {
			Rectangle b = item.getBounds();
			tree.redraw(0, b.y, tree.getClientArea().width, b.height, false);
		}
	}

	/** Repaints every row (connection or color settings changed, theme switched). */
	public static void refreshAll(Tree tree) {
		if (tree != null && !tree.isDisposed()) {
			tree.redraw();
		}
	}

	private void erase(Event e) {
		if (!(e.item instanceof TreeItem item) || !(item.getData() instanceof TabNode node)) {
			return;
		}
		Palette p = palette(node);
		if (p == null) {
			return;
		}
		boolean selected = (e.detail & SWT.SELECTED) != 0;
		Rectangle row = new Rectangle(0, e.y, tree.getClientArea().width, e.height);
		e.gc.setBackground(selected ? p.selected() : item == hot ? p.hot() : p.fill()); // as the horizontal tab: fill, lighter when hovered
		e.gc.fillRectangle(row);
		if (selected) {
			e.gc.setForeground(p.outline());
			e.gc.drawRectangle(row.x, row.y, row.width - 1, row.height - 1);
		}
		e.detail &= ~(SWT.SELECTED | SWT.HOT | SWT.BACKGROUND);
	}

	/**
	 * A 4 px bar at the left edge of the selected script row: the connection color when the script has one,
	 * otherwise a darker shade of the theme's selection color, so it reads on any theme.
	 */
	private void accentBar(Event e) {
		if (!(e.item instanceof TreeItem item) || !(item.getData() instanceof TabNode node) || (e.detail & SWT.SELECTED) == 0 || !accent()) {
			return;
		}
		Palette p = palette(node);
		if (p != null) {
			e.gc.setBackground(p.outline());
			e.gc.fillRectangle(0, e.y, 4, e.height);
			return;
		}
		org.eclipse.swt.graphics.RGB sel = tree.getDisplay().getSystemColor(SWT.COLOR_LIST_SELECTION).getRGB();
		Color bar = new Color(tree.getDisplay(), sel.red * 6 / 10, sel.green * 6 / 10, sel.blue * 6 / 10); // darker than the selection fill, so it shows against the row and the tree background
		e.gc.setBackground(bar);
		e.gc.fillRectangle(0, e.y, 4, e.height);
		bar.dispose();
	}

	/** Preference "accent" of this plug-in (default on): the slim bar on the selected script row. */
	private static boolean accent() {
		return org.eclipse.core.runtime.preferences.InstanceScope.INSTANCE.getNode("com.abapblog.verticaltabs").getBoolean("accent", true);
	}

	private Palette palette(TabNode node) {
		try {
			IEditorInput input = node.getEditorReference().getEditorInput();
			return ConnectionColors.of(input, baseTabFill());
		} catch (Exception ex) {
			return null;
		}
	}

	/** The editor tab fill the connection color is blended with: taken from the real editor tab folder. */
	private Color baseTabFill() {
		if (editorStack == null || editorStack.isDisposed()) {
			editorStack = findEditorStack(tree.getShell());
		}
		if (editorStack == null) {
			return tree.getBackground();
		}
		// DBeaverCTabFolderRenderer blends with the renderer's own selected-tab fill when it has exactly one,
		// otherwise with the folder's selection background; read it the same way so dark themes match.
		try {
			Object renderer = editorStack.getRenderer();
			var f = renderer.getClass();
			while (f != null && !f.getSimpleName().equals("CTabRendering")) {
				f = f.getSuperclass();
			}
			if (f != null) {
				var field = f.getDeclaredField("selectedTabFillColors");
				field.setAccessible(true);
				if (field.get(renderer) instanceof Color[] cs && cs.length == 1 && cs[0] != null && !cs[0].isDisposed()) {
					return cs[0];
				}
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			// fall through to the documented API
		}
		return editorStack.getSelectionBackground();
	}

	private static CTabFolder findEditorStack(Control c) {
		CTabFolder fallback = null;
		java.util.ArrayDeque<Control> todo = new java.util.ArrayDeque<>();
		todo.add(c);
		while (!todo.isEmpty()) {
			Control x = todo.poll();
			if (x instanceof CTabFolder f) {
				Object model = f.getData("modelElement");
				if (model instanceof org.eclipse.e4.ui.model.application.ui.MUIElement m && m.getTags().contains("EditorStack")) {
					return f;
				}
				if (fallback == null) {
					fallback = f;
				}
			}
			if (x instanceof org.eclipse.swt.widgets.Composite comp) {
				for (Control child : comp.getChildren()) {
					todo.add(child);
				}
			}
		}
		return fallback;
	}
}
