package com.abapblog.verticaltabs.handlers;

import java.net.URL;
import java.util.List;

import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.ActionContributionItem;
import org.eclipse.jface.action.IMenuCreator;
import org.eclipse.jface.action.Separator;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Menu;

import com.abapblog.verticaltabs.views.VTView;
import com.abapblog.verticaltabs.workspace.NewScript;

/**
 * Toolbar button "New script": a click creates a script with the folder's most
 * used connection; the arrow lists the folder's connections, most used first.
 */
public class NewScriptAction extends Action implements IMenuCreator {
	private Menu menu;

	public NewScriptAction() {
		super("New script", AS_DROP_DOWN_MENU);
		setId("com.abapblog.verticaltabs.newScript");
		setToolTipText("New SQL script with the folder's most used connection (arrow: choose a connection)");
		try {
			setImageDescriptor(ImageDescriptor.createFromURL(
					new URL("platform:/plugin/org.jkiss.dbeaver.ui/icons/sql/sql_script_create.svg")));
		} catch (java.net.MalformedURLException e) {
			// no icon
		}
		setMenuCreator(this);
	}

	@Override
	public void run() {
		new WorkspaceHandlers.NewScript().execute(null);
	}

	@Override
	public Menu getMenu(Control parent) {
		dispose();
		menu = new Menu(parent);
		String folder = WorkspaceHandlers.targetFolder();
		var shell = VTView.getTreeViewer().getTree().getShell();
		List<NewScript.Choice> choices = NewScript.choices(folder);
		for (NewScript.Choice c : choices) {
			add(new Action(c.name() + "  (" + c.count() + ")") {
				@Override
				public void run() {
					NewScript.create(shell, folder, c.id());
				}
			});
		}
		if (!choices.isEmpty()) {
			new Separator().fill(menu, -1);
		}
		add(new Action("Other connection...") {
			@Override
			public void run() {
				NewScript.createWithDialog(shell, folder);
			}
		});
		return menu;
	}

	private void add(Action a) {
		new ActionContributionItem(a).fill(menu, -1);
	}

	@Override
	public Menu getMenu(org.eclipse.swt.widgets.Menu parent) {
		return null;
	}

	@Override
	public void dispose() {
		if (menu != null) {
			menu.dispose();
			menu = null;
		}
	}
}
