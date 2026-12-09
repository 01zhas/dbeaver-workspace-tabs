package com.abapblog.verticaltabs.tree;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.ui.dialogs.FilteredTree;
import org.eclipse.ui.dialogs.PatternFilter;
import org.eclipse.ui.progress.WorkbenchJob;

public class VTFilteredTree extends FilteredTree {

	public VTFilteredTree(Composite parent, int treeStyle, PatternFilter filter, boolean useNewLook,
			boolean useFastHashLookup) {
		super(parent, treeStyle, filter, useNewLook, useFastHashLookup);
	}

	public void setFocusOnTree() {
		getViewer().getTree().setFocus();
	}

	public void setFocusOnFilter() {
		getFilterControl().setFocus();
	}

	/**
	 * Applies the search text. Matches are expanded for viewing without touching the
	 * user's saved expansion state; clearing the text restores that state.
	 */
	@Override
	protected WorkbenchJob doCreateRefreshJob() {
		return new WorkbenchJob("Refresh Filter") {//$NON-NLS-1$
			@Override
			public IStatus runInUIThread(IProgressMonitor monitor) {
				if (treeViewer.getControl().isDisposed()) {
					return Status.CANCEL_STATUS;
				}
				String text = getFilterString();
				if (text == null) {
					return Status.OK_STATUS;
				}
				long t0 = System.nanoTime();
				boolean initial = initialText != null && initialText.equals(text);
				boolean searching = !initial && !text.isBlank();
				getPatternFilter().setPattern(searching ? text : null);
				Control redrawFalseControl = treeComposite != null ? treeComposite : treeViewer.getControl();
				TreeContentProvider.setTrackExpansion(false);
				try {
					redrawFalseControl.setRedraw(false);
					treeViewer.refresh();
					if (searching) {
						treeViewer.expandAll();
					} else {
						TreeContentProvider.getTreeContentProvider(treeViewer).setExpandedElementsForTreeViewer();
					}
				} finally {
					TreeContentProvider.setTrackExpansion(true);
					redrawFalseControl.setRedraw(true);
				}
				com.abapblog.verticaltabs.workspace.Metrics.record("search", System.nanoTime() - t0);
				return Status.OK_STATUS;
			}
		};
	}

	@Override
	protected void updateToolbar(boolean visible) {
		super.updateToolbar(visible);
	}

}
