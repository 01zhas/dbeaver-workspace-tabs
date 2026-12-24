package com.abapblog.verticaltabs.views;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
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
				GC gc = new GC(this);
				gc.setFont(getDisplay().getSystemFont());
				Point e = gc.textExtent(text);
				gc.dispose();
				return new Point(6 + 16 + 6 + e.x + 8 + 10 + 6, Math.max(22, e.y + 6));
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

	private void paint(GC gc) {
		Point size = bar.getSize();
		Display d = bar.getDisplay();
		gc.setAntialias(SWT.ON);
		gc.setTextAntialias(SWT.ON);
		if (hover) {
			gc.setBackground(d.getSystemColor(SWT.COLOR_WIDGET_LIGHT_SHADOW));
			gc.setAlpha(90);
			gc.fillRoundRectangle(0, 1, size.x, size.y - 2, 6, 6);
			gc.setAlpha(255);
		}
		gc.setFont(d.getSystemFont());
		Point e = gc.textExtent(text);
		if (icon != null) {
			gc.drawImage(icon, 6, (size.y - 16) / 2);
		}
		gc.setForeground(d.getSystemColor(SWT.COLOR_WIDGET_FOREGROUND));
		gc.drawText(text, 6 + 16 + 6, (size.y - e.y) / 2, true);
		int ax = 6 + 16 + 6 + e.x + 8, ay = size.y / 2 - 1;
		gc.setBackground(d.getSystemColor(SWT.COLOR_WIDGET_FOREGROUND));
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
			bar.setToolTipText(TIP);
			bar.getDisplay().asyncExec(menu::dispose);
		});
		menu.setLocation(bar.toDisplay(0, bar.getSize().y));
		menu.setVisible(true);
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
		bar.getParent().layout(true, true);
		bar.redraw();
	}
}
