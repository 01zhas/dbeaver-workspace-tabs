package com.abapblog.verticaltabs.views;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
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
	private Combo combo;
	private final List<String> ids = new ArrayList<>();
	private WorkspaceModel.Listener modelListener;
	private Runnable activeListener;

	@Override
	protected Control createControl(Composite parent) {
		Composite box = new Composite(parent, SWT.NONE);
		GridLayout layout = new GridLayout(1, false);
		layout.marginWidth = 2;
		layout.marginHeight = 0;
		box.setLayout(layout);
		combo = new Combo(box, SWT.READ_ONLY | SWT.DROP_DOWN);
		combo.setToolTipText("Active project (top-level folder of Scripts)");
		combo.setLayoutData(new org.eclipse.swt.layout.GridData(150, SWT.DEFAULT));
		combo.addListener(SWT.Selection, e -> {
			int i = combo.getSelectionIndex();
			if (i > 0 && i < ids.size() && !ids.get(i).equals(NewScript.activeFolder())) {
				try {
					WorkspaceHandlers.ActivateFolder.activate(ids.get(i));
				} catch (RuntimeException ex) {
					com.abapblog.verticaltabs.Activator.getDefault().getLog().error("Switch project failed: " + ex, ex);
				}
			}
		});
		refresh();
		WorkspaceModel model = WorkspaceService.get().model();
		Display d = combo.getDisplay();
		modelListener = (affected, structural) -> {
			if (structural) {
				d.asyncExec(this::refresh);
			}
		};
		activeListener = () -> d.asyncExec(this::refresh);
		model.addListener(modelListener);
		NewScript.addActiveListener(activeListener);
		combo.addDisposeListener(e -> {
			model.removeListener(modelListener);
			NewScript.removeActiveListener(activeListener);
		});
		return box;
	}

	private void refresh() {
		if (combo == null || combo.isDisposed()) {
			return;
		}
		WorkspaceModel m = WorkspaceService.get().model();
		ids.clear();
		List<String> names = new ArrayList<>();
		ids.add(""); // first entry: no project chosen (a read-only combo cannot show free text)
		names.add("No project");
		for (WorkspaceModel.Item i : m.childrenOf(WorkspaceModel.ROOT)) {
			if (i.kind() == WorkspaceModel.Kind.FOLDER && !m.folder(i.id()).archived()) {
				ids.add(i.id());
				names.add(m.folder(i.id()).name());
			}
		}
		combo.setItems(names.toArray(new String[0]));
		int sel = ids.indexOf(NewScript.activeFolder());
		combo.select(Math.max(sel, 0));
		combo.getParent().getParent().layout(true);
	}
}
