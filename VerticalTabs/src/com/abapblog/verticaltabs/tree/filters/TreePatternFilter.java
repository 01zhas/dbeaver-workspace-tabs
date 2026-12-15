package com.abapblog.verticaltabs.tree.filters;

import org.eclipse.jface.preference.IPreferenceStore;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.ui.dialogs.PatternFilter;

import com.abapblog.verticaltabs.Activator;
import com.abapblog.verticaltabs.preferences.PreferenceConstants;
import com.abapblog.verticaltabs.tree.nodes.GroupNode;
import com.abapblog.verticaltabs.tree.nodes.TabNode;
import com.abapblog.verticaltabs.workspace.SearchIndex;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

/**
 * Tree filter backed by the {@link SearchIndex}: script names and aliases, folder
 * names, connections and SQL text (also of unsaved documents and of scripts in
 * collapsed folders). Parents of matches stay visible via {@link PatternFilter}.
 * The search runs once per pattern change, not once per row.
 */
public class TreePatternFilter extends PatternFilter {
	private static final IPreferenceStore preferenceStore = Activator.getDefault().getPreferenceStore();
	private static final String ANY = "*";

	public TreePatternFilter() {
		setIncludeLeadingWildcard(true);
		setPattern(ANY);
	}

	@Override
	public void setPattern(String patternString) {
		String text = patternString == null || patternString.isBlank() || ANY.equals(patternString.trim()) ? "" : patternString;
		super.setPattern(ANY); // keep the viewer filter active: it also applies the "only dirty" toggle
		WorkspaceService.get().runSearch(text);
	}

	@Override
	protected boolean isLeafMatch(final Viewer viewer, final Object element) {
		WorkspaceService ws = WorkspaceService.get();
		if (element instanceof TabNode leaf) {
			if (preferenceStore.getBoolean(PreferenceConstants.SHOW_ONLY_DIRTY_EDITORS) && !leaf.isDirtyEditor()) {
				return false;
			}
			return !ws.isSearching() || ws.matchFor(leaf.getKey()) != null;
		}
		if (element instanceof com.abapblog.verticaltabs.tree.nodes.ClosedTabNode c) {
			if (preferenceStore.getBoolean(PreferenceConstants.SHOW_ONLY_DIRTY_EDITORS)) {
				return false;
			}
			String name = SearchIndex.lower(c.getTitle());
			for (String t : SearchIndex.terms(ws.query())) {
				if (!name.contains(t)) {
					return false;
				}
			}
			return true;
		}
		if (element instanceof GroupNode g) { // an empty folder is shown if its own name matches
			if (preferenceStore.getBoolean(PreferenceConstants.SHOW_ONLY_DIRTY_EDITORS)) {
				return false;
			}
			if (!ws.isSearching()) {
				return true;
			}
			String name = SearchIndex.lower(g.getTitle());
			for (String t : SearchIndex.terms(ws.query())) {
				if (!name.contains(t)) {
					return false;
				}
			}
			return true;
		}
		return false;
	}

	@Override
	public boolean isElementVisible(Viewer viewer, Object element) {
		if (element instanceof GroupNode g && !WorkspaceService.get().isSearching()
				&& !preferenceStore.getBoolean(PreferenceConstants.SHOW_ONLY_DIRTY_EDITORS)) {
			return true; // empty folders must stay visible when nothing is being searched
		}
		return super.isElementVisible(viewer, element);
	}
}
