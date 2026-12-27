package com.abapblog.verticaltabs.views;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.eclipse.ui.menus.WorkbenchWindowControlContribution;

import com.abapblog.verticaltabs.handlers.WorkspaceHandlers;
import com.abapblog.verticaltabs.workspace.NewScript;
import com.abapblog.verticaltabs.workspace.WorkspaceModel;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

/**
 * The active project in DBeaver's main toolbar, next to the connection and schema selectors: a project is a top-level
 * folder of Scripts. Choosing one does what a double click on it in the panel does.
 */
public class ProjectSwitcher extends WorkbenchWindowControlContribution {
	private static final String TIP = "Active project (top-level folder of Scripts)";
	private Canvas bar;
	private String text = "No project";
	private org.eclipse.swt.graphics.Image icon;
	private boolean hover;
	private final List<String> ids = new ArrayList<>();
	private WorkspaceModel.Listener modelListener;
	private Runnable activeListener;

	@Override
	protected Control createControl(Composite parent) {
		bar = new Canvas(parent, SWT.DOUBLE_BUFFERED) {
			@Override
			public Point computeSize(int wHint, int hHint, boolean changed) {
				Point e = textSize();
				return new Point(6 + 16 + 6 + e.x + 8 + 10 + 6, hHint > 0 ? hHint : Math.max(22, e.y + 6));
			}
		};
		bar.setToolTipText(TIP);
		bar.setCursor(bar.getDisplay().getSystemCursor(SWT.CURSOR_HAND));
		bar.addPaintListener(e -> paint(e.gc));
		bar.addListener(SWT.MouseDown, e -> showMenu());
		bar.addListener(SWT.MouseEnter, e -> {
			hover = true;
			bar.redraw();
		});
		bar.addListener(SWT.MouseExit, e -> {
			hover = false;
			bar.redraw();
		});
		refresh();
		WorkspaceModel model = WorkspaceService.get().model();
		Display d = bar.getDisplay();
		modelListener = (affected, structural) -> {
			if (structural) {
				d.asyncExec(this::refresh);
			}
		};
		activeListener = () -> d.asyncExec(this::refresh);
		model.addListener(modelListener);
		NewScript.addActiveListener(activeListener);
		bar.addDisposeListener(e -> {
			model.removeListener(modelListener);
			NewScript.removeActiveListener(activeListener);
		});
		return bar;
	}

	/** The toolbar's own font and colours: they follow the theme, system colours stay black on a dark theme. */
	private Font font() {
		Font f = bar.getParent().getFont();
		return f != null ? f : bar.getDisplay().getSystemFont();
	}

	private Color foreground() {
		Color c = bar.getParent().getForeground();
		return c != null ? c : bar.getDisplay().getSystemColor(SWT.COLOR_WIDGET_FOREGROUND);
	}

	/** The name as drawn: a very long one is shortened (the tooltip has all of it), so the toolbar row never wraps. */
	static String shown(String name) {
		return name.length() <= 18 ? name : name.substring(0, 17) + "\u2026";
	}

	/** Width of the longest of the shown text and the widest project name, so a longer name is never cut off. */
	private Point textSize() {
		GC gc = new GC(bar);
		try {
			gc.setFont(font());
			Point e = gc.textExtent(shown(text));
			return new Point(Math.max(e.x, gc.textExtent("No project").x), e.y);
		} finally {
			gc.dispose();
		}
	}

	private void paint(GC gc) {
		Point size = bar.getSize();
		Display d = bar.getDisplay();
		gc.setAntialias(SWT.ON);
		gc.setTextAntialias(SWT.ON);
		if (hover) {
			gc.setBackground(foreground());
			gc.setAlpha(35);
			gc.fillRoundRectangle(0, 1, size.x, size.y - 2, 6, 6);
			gc.setAlpha(255);
		}
		gc.setFont(font());
		String label = shown(text);
		Point e = gc.textExtent(label);
		if (icon != null) {
			gc.drawImage(icon, 6, (size.y - 16) / 2);
		}
		gc.setForeground(foreground());
		gc.drawText(label, 6 + 16 + 6, (size.y - e.y) / 2, true);
		int ax = 6 + 16 + 6 + e.x + 8, ay = size.y / 2 - 1;
		gc.setBackground(foreground());
		gc.fillPolygon(new int[] { ax, ay - 1, ax + 10, ay - 1, ax + 5, ay + 5 });
	}

	private void showMenu() {
		WorkspaceModel m = WorkspaceService.get().model();
		Menu menu = new Menu(bar);
		String active = NewScript.activeFolder();
		for (WorkspaceModel.Item i : m.childrenOf(WorkspaceModel.ROOT)) {
			if (i.kind() != WorkspaceModel.Kind.FOLDER || m.folder(i.id()).archived()) {
				continue;
			}
			MenuItem mi = new MenuItem(menu, SWT.PUSH);
			String name = m.folder(i.id()).name();
			mi.setText(name);
			// the tile of the project; the active one carries the green dot
			mi.setImage(com.abapblog.verticaltabs.icons.Icons.getProject(name,
					com.abapblog.verticaltabs.icons.Icons.projectColor(name, m.folder(i.id()).color()),
					i.id().equals(active)));
			mi.addListener(SWT.Selection, e -> {
				if (!i.id().equals(NewScript.activeFolder())) {
					try {
						WorkspaceHandlers.ActivateFolder.activate(i.id());
					} catch (RuntimeException ex) {
						com.abapblog.verticaltabs.Activator.getDefault().getLog().error("Switch project failed: " + ex, ex);
					}
				}
			});
		}
		if (menu.getItemCount() == 0) {
			MenuItem none = new MenuItem(menu, SWT.PUSH);
			none.setText("No projects yet: create a folder in the panel");
			none.setEnabled(false);
		}
		bar.setToolTipText(null); // a tooltip would cover the top of the list
		menu.addListener(SWT.Hide, e -> {
			bar.getDisplay().asyncExec(() -> {
				menu.dispose();
				refresh(); // gives the tooltip back
			});
		});
		menu.setLocation(bar.toDisplay(0, bar.getSize().y));
		menu.setVisible(true);
	}

	/** The toolbar keeps the width it measured at the start: give the item the width of the new text. */
	private void fitToolItem() {
		Composite parent = bar.getParent();
		if (parent instanceof ToolBar tb) {
			int w = bar.computeSize(SWT.DEFAULT, SWT.DEFAULT).x;
			for (ToolItem item : tb.getItems()) {
				if (item.getControl() == bar && item.getWidth() != w) {
					item.setWidth(w);
				}
			}
		}
		parent.pack(true);
		parent.layout(true, true);
		for (Composite c = parent.getParent(); c != null && !(c instanceof org.eclipse.swt.widgets.Shell); c = c
				.getParent()) {
			c.layout(true, true); // the toolbar row keeps its measured size until every level is re-measured
		}
	}

	private void refresh() {
		if (bar == null || bar.isDisposed()) {
			return;
		}
		WorkspaceModel m = WorkspaceService.get().model();
		String active = NewScript.activeFolder();
		if (active != null && m.hasFolder(active)) {
			String name = m.folder(active).name();
			text = name;
			icon = com.abapblog.verticaltabs.icons.Icons.getProject(name,
					com.abapblog.verticaltabs.icons.Icons.projectColor(name, m.folder(active).color()), false);
		} else {
			text = "No project";
			icon = null;
		}
		bar.setToolTipText(active != null && m.hasFolder(active) ? TIP + ": " + text : TIP);
		fitToolItem();
		bar.redraw();
	}
}
