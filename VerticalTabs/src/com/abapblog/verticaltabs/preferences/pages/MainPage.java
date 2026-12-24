package com.abapblog.verticaltabs.preferences.pages;

import org.eclipse.jface.preference.BooleanFieldEditor;
import org.eclipse.jface.preference.FieldEditorPreferencePage;
import org.eclipse.jface.preference.IPreferenceStore;
import org.eclipse.jface.preference.RadioGroupFieldEditor;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;

import com.abapblog.verticaltabs.Activator;
import com.abapblog.verticaltabs.preferences.PreferenceConstants;
import com.abapblog.verticaltabs.preferences.TabNavigation;
import com.abapblog.verticaltabs.tree.TreeContentProvider;

public class MainPage extends FieldEditorPreferencePage implements IWorkbenchPreferencePage {
	private final IPreferenceStore store;
	public static final String ID = "com.abapblog.verticalTabs.preferences.MainPage";

	public MainPage() {
		super(GRID);
		this.store = Activator.getDefault().getPreferenceStore();
		setPreferenceStore(this.store);
		setDescription("Settings for the Workspace Tabs plug-in (a fork of Vertical Tabs)");
	}

	@Override
	public void init(IWorkbench workbench) {
		// TODO Auto-generated method stub

	}

	@Override
	protected void createFieldEditors() {
		addField(new BooleanFieldEditor(PreferenceConstants.SEPARATE_TABS_FOR_SPLITTED_EDITORS,
				"&Show separate tabs for splitted editors", getFieldEditorParent()));
		addField(new RadioGroupFieldEditor(PreferenceConstants.TAB_NAVIGATION, "Navigation to linked TAB by", 1,
				TabNavigation.toNamesAndKeys(), getFieldEditorParent(), true));

		addField(new BooleanFieldEditor(PreferenceConstants.SELECT_ACTIVE_TAB_IN_TREE,
				"&Select active tab in tree and expand its parent", getFieldEditorParent()));

		addField(new BooleanFieldEditor(PreferenceConstants.FILE_NEW_SCRIPTS,
				"&New scripts go into the active project (moved from DBeaver's connection folder)",
				getFieldEditorParent()));

		addField(new BooleanFieldEditor(PreferenceConstants.HOVER_ENABLED, "Show &SQL preview when hovering a script",
				getFieldEditorParent()));
		org.eclipse.jface.preference.IntegerFieldEditor delay = new org.eclipse.jface.preference.IntegerFieldEditor(
				PreferenceConstants.HOVER_DELAY_MS, "Preview delay (ms):", getFieldEditorParent());
		delay.setValidRange(0, 5000);
		addField(delay);
		org.eclipse.jface.preference.IntegerFieldEditor lines = new org.eclipse.jface.preference.IntegerFieldEditor(
				PreferenceConstants.HOVER_LINES, "Preview lines:", getFieldEditorParent());
		lines.setValidRange(1, 500);
		addField(lines);

	}

	@Override
	protected void performApply() {
		super.performApply();
		TreeContentProvider.getNodesFactory().removeSplittedEditorNodes();
		TreeContentProvider.getNodesFactory().AddSplittedEditorNodes();
	}

//Apply&Close
	@Override
	public boolean performOk() {
		final Boolean ApplyClose = super.performOk();
		TreeContentProvider.getNodesFactory().removeSplittedEditorNodes();
		TreeContentProvider.getNodesFactory().AddSplittedEditorNodes();
		return ApplyClose;
	}
}
