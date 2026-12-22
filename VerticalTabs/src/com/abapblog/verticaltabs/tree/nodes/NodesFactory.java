package com.abapblog.verticaltabs.tree.nodes;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.RegistryFactory;
import org.eclipse.jface.preference.IPreferenceStore;
import org.eclipse.ui.IEditorReference;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;

import com.abapblog.verticaltabs.Activator;
import com.abapblog.verticaltabs.icons.Icons;
import com.abapblog.verticaltabs.preferences.PreferenceConstants;
import com.abapblog.verticaltabs.tree.TreeContentProvider;
import com.abapblog.verticaltabs.workspace.WorkspaceModel;
import com.abapblog.verticaltabs.workspace.WorkspaceModel.Item;
import com.abapblog.verticaltabs.workspace.WorkspaceModel.Kind;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

/**
 * Creates and keeps the tree nodes. The folder structure of the "manual" tree
 * is owned by the {@link WorkspaceModel}; {@link #syncStructure()} rebuilds the
 * node links from it (in memory, O(number of tabs)).
 */
public class NodesFactory {

	HashMap<IEditorReference, TabNode> tabNodes = new HashMap<IEditorReference, TabNode>();
	HashMap<IProject, ProjectNode> projectNodes = new HashMap<IProject, ProjectNode>();
	private final HashMap<String, TabNode> tabsByKey = new HashMap<>();
	private final HashMap<String, GroupNode> folderNodes = new HashMap<>();
	private final HashMap<String, ClosedTabNode> closedNodes = new HashMap<>();
	private HashMap<TabNode, TabNode> splitTabNodes = new HashMap<>(); // Cloned/Parent
	private final static IPreferenceStore store = Activator.getDefault().getPreferenceStore();

	public NodesFactory(TreeContentProvider contentProvider) {
	}

	private WorkspaceModel model() {
		return WorkspaceService.get().model();
	}

	public void removeTabNode(IEditorReference editorReference) throws PartInitException {
		TabNode tabNode = getTabNodes().remove(editorReference);
		if (tabNode == null) {
			return;
		}
		ProjectNode projectNode = getProjectNodes().get(tabNode.getProject());
		if (projectNode != null) {
			projectNode.removeChild(tabNode);
			if (!projectNode.hasChildren()) {
				TreeContentProvider.getProjectsRoot().removeChild(projectNode);
			}
		}
		if (tabsByKey.get(tabNode.getKey()) == tabNode) {
			tabsByKey.remove(tabNode.getKey());
		}
		getSplitTabNodes().remove(tabNode);
		WorkspaceService.get().unregisterTab(tabNode.getKey());
		if (tabNode.getParent() != null) {
			tabNode.getParent().removeChild(tabNode);
		}
		TreeContentProvider.getManualRoot().removeChild(tabNode);
	}

	/** An open editor's key changed (file renamed). */
	public void rekey(String oldKey, TabNode node) {
		if (tabsByKey.get(oldKey) == node) {
			tabsByKey.remove(oldKey);
		}
		tabsByKey.put(node.getKey(), node);
		syncStructure();
	}

	/** The file behind a tab was moved. The node may already have followed through its editor. */
	public void move(String oldKey, String newKey) {
		TabNode node = tabsByKey.remove(oldKey);
		if (node != null) {
			node.setKey(newKey);
			tabsByKey.put(newKey, node);
			WorkspaceService.get().attach(newKey, node.getEditorReference());
			WorkspaceService.get().updateMeta(newKey, node.getEditorReference());
		}
	}

	public void remove(TabNode node) {
		try {
			removeTabNode(node.getEditorReference());
		} catch (PartInitException e) {
			e.printStackTrace();
		}
	}

	public TabNode getTabNodeByKey(String key) {
		return tabsByKey.get(key);
	}

	public GroupNode getFolderNode(String folderId) {
		return folderNodes.get(folderId);
	}

	public TabNode getTabNode(IEditorReference editorReference) throws PartInitException {
		TabNode existing = getTabNodes().get(editorReference);
		if (existing != null)
			return existing;
		return createTabNode(editorReference);
	}

	private TabNode createTabNode(IEditorReference editorReference) throws PartInitException {
		TabNode tabNode = getTabNodeFromExtension(editorReference);
		if (tabNode == null) {
			tabNode = new TabNode(editorReference);
		}
		getTabNodes().put(editorReference, tabNode);
		tabsByKey.put(tabNode.getKey(), tabNode);
		ProjectNode projectNode = getProjectNode(tabNode.getProject());
		projectNode.addChild(tabNode);
		if (!TreeContentProvider.getProjectsRoot().contains(projectNode)) {
			TreeContentProvider.getProjectsRoot().addChild(projectNode);
		}
		return tabNode;
	}

	public ProjectNode getProjectNode(IProject project) {
		if (getProjectNodes().containsKey(project))
			return getProjectNodes().get(project);
		return createProjectNode(project);
	}

	private ProjectNode createProjectNode(IProject project) {
		ProjectNode projectNode;
		try {
			projectNode = new ProjectNode(project);
		} catch (Exception e) {
			projectNode = new ProjectNode();
		}
		TreeContentProvider.getExpandedProjects().add(projectNode);
		getProjectNodes().put(project, projectNode);
		TreeContentProvider.getProjectsRoot().addChild(projectNode);
		return projectNode;
	}

	/**
	 * Rebuilds the manual tree (folders and tabs) from the model. Folder nodes keep
	 * their identity per folder id, so expansion and selection survive.
	 */
	public void syncStructure() {
		WorkspaceModel m = model();
		Set<String> live = new HashSet<>();
		RootNode root = TreeContentProvider.getManualRoot();
		if (root == null) {
			return;
		}
		build(m, WorkspaceModel.ROOT, root, live);
		folderNodes.keySet().retainAll(live);
		closedNodes.keySet().removeIf(k -> m.tab(k) == null || !(m.tab(k).closed() || m.tab(k).live() || !WorkspaceModel.ROOT.equals(m.tab(k).container())));
	}

	private void build(WorkspaceModel m, String container, TreeNode parent, Set<String> live) {
		parent.clearChildren();
		int i = 0;
		for (Item item : m.childrenOf(container)) {
			if (item.kind() == Kind.FOLDER) {
				WorkspaceModel.Folder f = m.folder(item.id());
				GroupNode g = folderNodes.get(f.id());
				if (g == null) {
					g = new GroupNode(f.id(), f.name(), Icons.getIcon(Icons.ICON_FOLDER_OPEN));
					folderNodes.put(f.id(), g);
				}
				live.add(f.id());
				g.setTitle(f.name());
				g.setColor(f.color());
				g.setSortIndex(i++);
				parent.addChild(g);
				build(m, f.id(), g, live);
			} else {
				TabNode t = tabsByKey.get(item.id());
				if (t != null) {
					t.setSortIndex(i++);
					parent.addChild(t);
				} else {
					ClosedTabNode c = closedNode(m, item.id());
					if (c != null) {
						c.setSortIndex(i++);
						parent.addChild(c);
					}
				}
			}
		}
	}

	/** The row of a script whose folder was closed, or null if the script is open, not closed, or its file is gone. */
	private ClosedTabNode closedNode(WorkspaceModel m, String key) {
		WorkspaceModel.TabInfo info = m.tab(key);
		// A script without editor is a row when it was closed, when its editor was open at the last save (an exit that
		// did not restore it), or when it sits in a folder: that also brings back the folders of versions that dropped
		// the row when the editor was closed.
		if (info == null || !(info.closed() || info.live() || !WorkspaceModel.ROOT.equals(info.container()))) {
			closedNodes.remove(key);
			return null;
		}
		ClosedTabNode c = closedNodes.get(key);
		if (c == null || !c.getTitle().equals(info.alias() != null ? info.alias() : c.getFile().getName())) {
			org.eclipse.core.resources.IFile file = ClosedTabNode.fileOf(key);
			if (file == null || !file.exists()) {
				return null;
			}
			c = new ClosedTabNode(key, file);
			closedNodes.put(key, c);
		}
		return c;
	}

	public ClosedTabNode getClosedNode(String key) {
		return closedNodes.get(key);
	}

	public HashMap<IEditorReference, TabNode> getTabNodes() {
		return tabNodes;
	}

	public HashMap<IProject, ProjectNode> getProjectNodes() {
		return projectNodes;
	}

	public void dispose() {
		WorkspaceService.get().dispose();
	}

	/**
	 * Map of Nodes with Splitted Editor ClonnedNode/OriginalNode
	 */
	public HashMap<TabNode, TabNode> getSplitTabNodes() {
		return splitTabNodes;
	}

	public void setSplitTabNodes(HashMap<TabNode, TabNode> splitTabNodes) {
		this.splitTabNodes = splitTabNodes;
	}

	public void addEditorReferenceToNodesAndGroups(IEditorReference editorReference) {
		try {
			getTabNode(editorReference);
			syncStructure();
		} catch (PartInitException e) {
			e.printStackTrace();
		} catch (SplittedEditorTabNotAllowedException e) {

		}
	}

	public void removeSplittedEditorNodes() {
		if (!store.getBoolean(PreferenceConstants.SEPARATE_TABS_FOR_SPLITTED_EDITORS)) {
			Set<TabNode> keys = getSplitTabNodes().keySet();
			for (TabNode tn : keys.toArray(new TabNode[keys.size()])) {
				try {
					removeTabNode(tn.getEditorReference());
				} catch (PartInitException e) {
					e.printStackTrace();
				}
			}
			syncStructure();
			TreeContentProvider.refreshTree();
		}
	}

	public void AddSplittedEditorNodes() {
		if (store.getBoolean(PreferenceConstants.SEPARATE_TABS_FOR_SPLITTED_EDITORS)) {
			IEditorReference[] editorReferences = PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage()
					.getEditorReferences();
			for (int i = 0; i < editorReferences.length; i++) {
				try {
					editorReferences[i].getEditor(false);
				} catch (Exception e) {
				}
				addEditorReferenceToNodesAndGroups(editorReferences[i]);
			}
			TreeContentProvider.refreshTree();
		}
	}

	private TabNode getTabNodeFromExtension(IEditorReference editorReference) {
		TabNode extendedTab = null;
		IConfigurationElement[] config = RegistryFactory.getRegistry()
				.getConfigurationElementsFor(ITabNodeExtension.TAB_NODE_EXTENSION_ID);
		try {
			for (IConfigurationElement ce : config) {
				final Object o = ce.createExecutableExtension("class");
				if (o instanceof ITabNodeExtension) {
					ITabNodeExtension tabNodeExtension = (ITabNodeExtension) o;
					return tabNodeExtension.createExtendedTabNode(editorReference);
				}
			}
		} catch (Exception ex) {
			System.out.println(ex.getMessage());
		}
		return extendedTab;
	}

}
