package com.abapblog.verticaltabs.tree;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map.Entry;
import java.util.LinkedHashSet;
import java.util.Set;

import org.eclipse.core.resources.IFile;
import org.eclipse.jface.preference.IPreferenceStore;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.ui.IEditorReference;
import org.eclipse.ui.IPartListener2;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchListener;
import org.eclipse.ui.IWorkbenchPartReference;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;

import com.abapblog.verticaltabs.Activator;
import com.abapblog.verticaltabs.handlers.GroupByProject;
import com.abapblog.verticaltabs.preferences.PreferenceConstants;
import com.abapblog.verticaltabs.tree.filters.LinkedWithProjectFilter;
import com.abapblog.verticaltabs.tree.nodes.ClosedTabNode;
import com.abapblog.verticaltabs.tree.nodes.GroupNode;
import com.abapblog.verticaltabs.tree.nodes.ITreeNode;
import com.abapblog.verticaltabs.tree.nodes.NodesFactory;
import com.abapblog.verticaltabs.tree.nodes.ProjectNode;
import com.abapblog.verticaltabs.tree.nodes.RootNode;
import com.abapblog.verticaltabs.tree.nodes.SplittedEditorTabNotAllowedException;
import com.abapblog.verticaltabs.tree.nodes.TabNode;
import com.abapblog.verticaltabs.tree.nodes.TreeNode;
import com.abapblog.verticaltabs.views.VTView;
import com.abapblog.verticaltabs.workspace.WorkspaceModel;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

public class TreeContentProvider implements ITreeContentProvider, IPartListener2, IWorkbenchListener {
	private static RootNode invisibleRoot;
	private static RootNode projectsRoot;
	private static RootNode manualRoot;
	private static List<Object> expandedProjects = new ArrayList<>();
	private static TreeViewer treeViewer;
	private static NodesFactory nodesFactory;
	private static TreeContentProvider contentProvider;
	private final static IPreferenceStore store = Activator.getDefault().getPreferenceStore();
	public static TabNode tabNodeToSelect = null;

	private TreeContentProvider(TreeViewer treeViewer) {
		createPartListener();
		setTreeViewer(treeViewer);
		PlatformUI.getWorkbench().addWorkbenchListener(this);
		addExpandCollapseListeners(treeViewer);

	}

	private static void setTreeViewer(TreeViewer treeViewer) {
		TreeContentProvider.treeViewer = treeViewer;
	}

	public static TreeContentProvider getTreeContentProvider(TreeViewer treeViewer) {
		if (contentProvider == null) {
			contentProvider = new TreeContentProvider(treeViewer);
			nodesFactory = new NodesFactory(contentProvider);
			contentProvider.initialize();
		} else {
			setTreeViewer(treeViewer);
			addExpandCollapseListeners(treeViewer);
		}
		return contentProvider;

	}

	/** While true (search auto-expansion, programmatic restore) expand events must not overwrite the user's saved state. */
	private static boolean trackExpansion = true;

	public static void setTrackExpansion(boolean track) {
		trackExpansion = track;
	}

	private static void addExpandCollapseListeners(TreeViewer treeViewer) {
		treeViewer.getTree().addListener(SWT.Expand, event -> trackExpanded(event.item, true));
		treeViewer.getTree().addListener(SWT.Collapse, event -> trackExpanded(event.item, false));
	}

	private static void trackExpanded(org.eclipse.swt.widgets.Widget item, boolean expanded) {
		if (!trackExpansion) {
			return;
		}
		ITreeNode treeNode = (ITreeNode) item.getData();
		if (treeNode instanceof GroupNode g) {
			WorkspaceService.get().model().setExpanded(g.getFolderId(), expanded);
			WorkspaceService.get().requestSave();
		} else if (treeNode instanceof ProjectNode) {
			if (expanded) {
				expandedProjects.add(treeNode);
			} else {
				expandedProjects.remove(treeNode);
			}
		}
	}

	private void createPartListener() {
		final IWorkbenchWindow workbenchWindow = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
		workbenchWindow.getPartService().addPartListener(this);
	}

	@Override
	public Object[] getElements(Object inputElement) {
		if (getInvisibleRoot() == null)
			initialize();
		return getChildren(getInvisibleRoot());
	}

	@Override
	public Object[] getChildren(Object parent) {
		if (parent instanceof ITreeNode) {
			return ((ITreeNode) parent).getChildren();
		}
		return new Object[0];
	}

	@Override
	public Object getParent(Object child) {
		if (child instanceof TabNode t) {
			// A tab is shown in exactly one place per grouping mode: ask the structure, not a shared pointer.
			if (invisibleRoot == projectsRoot) {
				return nodesFactory.getProjectNodes().get(t.getProject());
			}
			WorkspaceModel.TabInfo info = WorkspaceService.get().model().tab(t.getKey());
			return containerNode(info == null ? WorkspaceModel.ROOT : info.container());
		}
		if (child instanceof GroupNode g) {
			WorkspaceModel.Folder f = WorkspaceService.get().model().folder(g.getFolderId());
			return f == null ? null : containerNode(f.parent());
		}
		if (child instanceof ITreeNode) {
			return ((ITreeNode) child).getParent();
		}
		return null;
	}

	/** Tabs (recursively) shown under a folder: what the folder's counter displays. */
	public static int countTabs(GroupNode g) {
		return WorkspaceService.get().model().countTabs(g.getFolderId(), k -> nodesFactory.getTabNodeByKey(k) != null || nodesFactory.getClosedNode(k) != null);
	}

	private static ITreeNode containerNode(String containerId) {
		return WorkspaceModel.ROOT.equals(containerId) ? manualRoot : nodesFactory.getFolderNode(containerId);
	}

	@Override
	public boolean hasChildren(Object parent) {
		if (parent instanceof ITreeNode)
			return ((ITreeNode) parent).hasChildren();
		return false;
	}

	public void initialize() {

		try {
			createRootNodes();
			createTabNodes();
			nodesFactory.syncStructure();
			setInitialRootNode();
			WorkspaceService.get().model().addListener(TreeContentProvider::onModelChanged);
			WorkspaceService.get().setSearchDataChanged(TreeContentProvider::refreshFilter);

		} catch (Exception e) {
			e.printStackTrace();
		}

	}

	public static void setInitialRootNode() {
		if (Boolean.TRUE.equals(GroupByProject.getGroupByProjectPreference())) {
			invisibleRoot = getProjectsRoot();
			GroupByProject.setToggleStatus(true);
			return;
		}
		GroupByProject.setToggleStatus(false);
		invisibleRoot = getManualRoot();
	}

	private void createTabNodes() {
		IEditorReference[] editorReferences = PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage()
				.getEditorReferences();
		createEntriesForOpenedEditors(editorReferences);
	}

	private static void createRootNodes() {
		invisibleRoot = new RootNode();
		setProjectsRoot(new RootNode());
		setManualRoot(new RootNode());
	}

	private void createEntriesForOpenedEditors(IEditorReference[] editorReferences) {
		for (int i = 0; i < editorReferences.length; i++) {
			try {
				editorReferences[i].getEditor(false);
			} catch (Exception e) {

			}
			nodesFactory.addEditorReferenceToNodesAndGroups(editorReferences[i]);
		}
	}

	public static TreeNode getInvisibleRoot() {
		return invisibleRoot;
	}

	@Override
	public void partOpened(IWorkbenchPartReference partRef) {
		addOpenOrActivatedEditor(partRef);
	}

	@Override
	public void partClosed(IWorkbenchPartReference partRef) {
		removeClosedTab(partRef);

	}

	public static void removeClosedTab(IWorkbenchPartReference partRef) {
		if (nodesFactory == null)
			return;
		if (partRef instanceof IEditorReference) {
			IEditorReference er = (IEditorReference) partRef;
			try {
				TabNode tn = nodesFactory.getTabNodes().get(er);
				if (tn == null) {
					return;
				}
				IFile file = tn.fileOf();
				boolean fileGone = file != null && !file.exists();
				if (tn.isPinned() && !fileGone) {
					WorkspaceService.get().detachDocument(tn.getKey());
					tn.atClose(partRef);
					return;
				}
				nodesFactory.removeTabNode(er);
				if (fileGone) {
					WorkspaceService.get().model().forgetTab(tn.getKey());
				} else if (file != null && !PlatformUI.getWorkbench().isClosing()
						&& ClosedTabNode.fileOf(tn.getKey()) != null) {
					// any close leaves the script in the panel as a row without editor
					WorkspaceService.get().model().setClosed(tn.getKey(), true);
				}
				if (tn.getClonedFrom() != null) {
					TabNode cn = nodesFactory.getTabNodes().get(tn.getClonedFrom());
					if (cn != null) {
						cn.setSplitIndex(TabNode.SPLIT_INDEX_NONE);
						cn.setSplitTag("");
					}
				}
				nodesFactory.syncStructure();
				refreshTree();
			} catch (PartInitException e) {
				e.printStackTrace();
			} catch (SplittedEditorTabNotAllowedException e) {
			}
		}
	}

	/** After bulk closes: drop nodes whose editor is gone. Runs once, after the UI settles; no sleeping. */
	public static void removeClosedTabs() {
		Display.getDefault().asyncExec(() -> {
			try {
				IEditorReference[] editorReferences = PlatformUI.getWorkbench().getActiveWorkbenchWindow()
						.getActivePage().getEditorReferences();
				List<IEditorReference> erList = new ArrayList<IEditorReference>(Arrays.asList(editorReferences));
				for (Entry<IEditorReference, TabNode> set : new ArrayList<>(nodesFactory.getTabNodes().entrySet())) {
					if (!erList.contains(set.getKey()) && !set.getValue().isPinned())
						nodesFactory.removeTabNode(set.getKey());
				}
				nodesFactory.syncStructure();
				TreeContentProvider.refreshTree();
			} catch (Exception e) {
				e.printStackTrace();
			}
		});
	}

	@Override
	public void partActivated(IWorkbenchPartReference partRef) {
		addOpenOrActivatedEditor(partRef);
	}

	private void addOpenOrActivatedEditor(IWorkbenchPartReference partRef) {
		long t0 = System.nanoTime();
		try {
			addOpenOrActivatedEditor0(partRef);
		} finally {
			com.abapblog.verticaltabs.workspace.Metrics.record("activation", System.nanoTime() - t0);
		}
	}

	private void addOpenOrActivatedEditor0(IWorkbenchPartReference partRef) {
		com.abapblog.verticaltabs.workspace.SqlPreview.hide();
		boolean partInTabs = false;
		if (partRef instanceof IEditorReference) {
			IEditorReference er = (IEditorReference) partRef;
			Boolean needsRefresh = updateLinkingWithProject(er);
			partInTabs = nodesFactory.getTabNodes().containsKey(er);
			if (!partInTabs) {
				nodesFactory.addEditorReferenceToNodesAndGroups(er);
				revealPending = true; // its row exists only after the refresh below
				try {
					tabNodeToSelect = nodesFactory.getTabNode(er);
				} catch (PartInitException e) {
					e.printStackTrace();
				}
				refreshTree();
			} else {
				WorkspaceService.get().attach(tabNodeToSelectKey(er), er);
				try {
					tabNodeToSelect = nodesFactory.getTabNode(er);
				} catch (PartInitException e) {
					e.printStackTrace();
				}
				try {
					nodesFactory.getTabNode(er).updateFromEditorReferenece();
				} catch (PartInitException e) {
					e.printStackTrace();
				} catch (SplittedEditorTabNotAllowedException e) {

				}
				if (needsRefresh) {
					revealPending = true;
					refreshTree();
				}
			}

			selectTabInTreeViewer(er);

		}
	}

	private static String tabNodeToSelectKey(IEditorReference er) {
		TabNode t = nodesFactory.getTabNodes().get(er);
		return t == null ? "" : t.getKey();
	}

	private Boolean updateLinkingWithProject(IEditorReference er) {
		if (store.getBoolean(PreferenceConstants.LING_WITH_PROJECT)) {
			return LinkedWithProjectFilter.setLinkedProjectName(er);
		}
		return false;
	}

	private void selectTabInTreeViewer(IEditorReference er) {
		if (store.getBoolean(PreferenceConstants.SELECT_ACTIVE_TAB_IN_TREE) == true) {
			try {
				select(nodesFactory.getTabNode(er));
			} catch (PartInitException e) {
				e.printStackTrace();
			}
		}
	}

	/** Fast path: the row exists and is already selected, or can be selected directly, without re-sorting the siblings. */
	private static void select(TabNode node) {
		org.eclipse.swt.widgets.Tree tree = treeViewer.getTree();
		org.eclipse.swt.widgets.Widget w = treeViewer.testFindItem(node);
		if (w instanceof org.eclipse.swt.widgets.TreeItem item && !item.isDisposed()) {
			org.eclipse.swt.widgets.TreeItem[] sel = tree.getSelection();
			if (sel.length == 1 && sel[0] == item) {
				return;
			}
			tree.setSelection(item);
			tree.showItem(item);
			return;
		}
		treeViewer.expandToLevel(node, 0);
		treeViewer.setSelection(new StructuredSelection(node));
	}

	private static void selectTabInTreeViewer() {
		if (tabNodeToSelect == null)
			return;
		if (store.getBoolean(PreferenceConstants.SELECT_ACTIVE_TAB_IN_TREE) == true) {
			select(tabNodeToSelect);
		}
	}

	private static void getExpandedElementsIntoList(List<Object> list) {
		if (!store.getBoolean(PreferenceConstants.LING_WITH_PROJECT)) {
			list.clear();
		}
		for (Object expanded : treeViewer.getExpandedElements()) {
			if (!list.contains(list))
				list.add(expanded);
		}
	}

	private static boolean fullRefreshPending;
	private static final Set<ITreeNode> nodesToUpdate = new LinkedHashSet<>();
	private static final Set<String> containersToRefresh = new LinkedHashSet<>();

	/** Whole-tree refresh, coalesced: any number of requests in one UI turn cost one refresh. */
	public static void refreshTree() {
		if (treeViewer == null)
			return;
		fullRefreshPending = true;
		scheduleFlush();
	}

	/** Label-only update of one node (title, dirty, icon): no structural work. */
	public static void refreshNode(ITreeNode node) {
		if (treeViewer == null)
			return;
		nodesToUpdate.add(node);
		scheduleFlush();
	}

	/** Re-filters after indexed text changed while a search is active. */
	public static void refreshFilter() {
		refreshTree();
	}

	static void onModelChanged(Set<String> containers, boolean structural) {
		if (nodesFactory == null || treeViewer == null) {
			return;
		}
		// always: a folder's name and colour are copied to its node here, also for "non-structural" changes
		nodesFactory.syncStructure();
		containersToRefresh.addAll(containers);
		scheduleFlush();
	}

	private static boolean flushScheduled;
	/** A script just became active and its row still has to be selected once the tree is refreshed. */
	private static boolean revealPending;

	private static void scheduleFlush() {
		if (flushScheduled || treeViewer == null)
			return;
		flushScheduled = true;
		Display.getDefault().asyncExec(TreeContentProvider::flush);
	}

	private static void flush() {
		flushScheduled = false;
		long t0 = System.nanoTime();
		TreeViewer tv = treeViewer;
		if (tv == null || tv.getControl().isDisposed()) {
			return;
		}
		Control c = tv.getControl();
		try {
			c.setRedraw(false);
			if (fullRefreshPending || containersToRefresh.contains(WorkspaceModel.ROOT)
					|| invisibleRoot == projectsRoot && !containersToRefresh.isEmpty()) {
				tv.refresh();
				contentProvider.setExpandedElementsForTreeViewer();
			} else {
				for (String id : containersToRefresh) {
					GroupNode g = nodesFactory.getFolderNode(id);
					if (g != null) {
						tv.refresh(g);
					}
				}
				// removed folders: their old parent is in the set as well, so nothing else to do
			}
			if (!nodesToUpdate.isEmpty()) {
				tv.update(nodesToUpdate.toArray(), null);
			}
			if (revealPending) {
				selectTabInTreeViewer();
			}
		} catch (Exception e) {
			e.printStackTrace();
		} finally {
			fullRefreshPending = false;
			revealPending = false;
			containersToRefresh.clear();
			nodesToUpdate.clear();
			c.setRedraw(true);
			com.abapblog.verticaltabs.workspace.Metrics.record("treeUpdate", System.nanoTime() - t0);
		}
	}

	public void setExpandedElementsForTreeViewer() {
		try {
			if (invisibleRoot.equals(projectsRoot) && getExpandedProjects() != null)
				treeViewer.setExpandedElements(getExpandedProjects().toArray());
			if (invisibleRoot.equals(manualRoot)) {
				boolean was = trackExpansion;
				trackExpansion = false;
				try {
					List<Object> expanded = new ArrayList<>();
					for (WorkspaceModel.Folder f : WorkspaceService.get().model().folders()) {
						GroupNode g = nodesFactory.getFolderNode(f.id());
						if (g != null && f.expanded()) {
							expanded.add(g);
						}
					}
					treeViewer.setExpandedElements(expanded.toArray());
				} finally {
					trackExpansion = was;
				}
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	@Override
	public void inputChanged(Viewer viewer, Object oldInput, Object newInput) {
//https://stackoverflow.com/questions/12480402/adding-a-remove-button-to-a-column-in-a-table
		TreeViewer tv = (TreeViewer) viewer;
		// This will dispose of all the control button that were created previously
		if (tv.getTree() != null && tv.getTree().getChildren() != null) {
			for (Control item : tv.getTree().getChildren()) {
				// at this point there are no other controls embedded in the viewer, however
				// different instances may require more checking of the controls here.
				if ((item != null) && (!item.isDisposed())) {
					item.dispose();
				}

			}
		}
	}

	@Override
	public void dispose() {
		nodesFactory.dispose();
		clearTreeViewer();
	}

	private static void clearTreeViewer() {
		TreeContentProvider.treeViewer = null;
	}

	private void removePartListener() {
		PlatformUI.getWorkbench().getActiveWorkbenchWindow().getPartService().removePartListener(this);
	}

	private static void setInvisibleRoot(RootNode root) {
		if (invisibleRoot.equals(projectsRoot))
			getExpandedElementsIntoList(expandedProjects);
		invisibleRoot = root;

		VTView.changeColumnsVisibility();

		if (invisibleRoot.equals(projectsRoot)) {
			VTView.hideProjectColumn();
		}

	}

	public static RootNode getProjectsRoot() {
		return projectsRoot;
	}

	private static void setProjectsRoot(RootNode projectsRoot) {
		TreeContentProvider.projectsRoot = projectsRoot;
	}

	public static RootNode getManualRoot() {
		return manualRoot;
	}

	private static void setManualRoot(RootNode manualRoot) {
		TreeContentProvider.manualRoot = manualRoot;
	}

	public static NodesFactory getNodesFactory() {
		return nodesFactory;
	}

	public void toggleGrouping(Boolean groupByProject) {
		if (Boolean.TRUE.equals(groupByProject)) {
			if (!invisibleRoot.equals(projectsRoot)) {
				setInvisibleRoot(projectsRoot);
				refreshTree();
			}
		} else {
			if (invisibleRoot.equals(projectsRoot)) {
				setInvisibleRoot(manualRoot);
				refreshTree();
			}
		}
	}

	@Override
	public boolean preShutdown(IWorkbench workbench, boolean forced) {
		removePartListener();
		for (TabNode node : nodesFactory.getTabNodes().values()) {
			if (node.isPinned() && node.isOpenable() && node.isClosed()) {
				node.open();
			}
		}
		return true;
	}

	@Override
	public void postShutdown(IWorkbench workbench) {
		// Not Needed at the moment
	}

	public static List<Object> getExpandedProjects() {
		return expandedProjects;
	}


}
