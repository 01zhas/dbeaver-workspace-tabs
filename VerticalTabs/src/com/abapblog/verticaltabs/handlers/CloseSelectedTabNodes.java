package com.abapblog.verticaltabs.handlers;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.commands.IHandler;
import org.eclipse.core.commands.IHandlerListener;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.ui.IEditorReference;

import com.abapblog.verticaltabs.tree.TreeContentProvider;
import com.abapblog.verticaltabs.tree.nodes.GroupNode;
import com.abapblog.verticaltabs.tree.nodes.ITreeNode;
import com.abapblog.verticaltabs.tree.nodes.ProjectNode;
import com.abapblog.verticaltabs.tree.nodes.TabNode;
import com.abapblog.verticaltabs.views.VTView;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

/**
 * Delete key in the view: closes the selected scripts. A selected folder is removed the same way as "Delete folder
 * (keeps scripts)": its contents move up one level and nothing is closed. Only a project row closes its scripts.
 */
public class CloseSelectedTabNodes implements IHandler {

	@Override
	public void addHandlerListener(IHandlerListener handlerListener) {
		// TODO Auto-generated method stub

	}

	@Override
	public void dispose() {
		// TODO Auto-generated method stub

	}

	@Override
	public Object execute(ExecutionEvent event) throws ExecutionException {
		List<IEditorReference> editorReferencesToClose = new ArrayList<>();
		List<String> foldersToDelete = new ArrayList<>();
		IStructuredSelection selection;
		selection = (IStructuredSelection) VTView.getTreeViewer().getSelection();
		for (Object selectedNode : selection) {
			if (selectedNode instanceof TabNode) {
				TabNode tabNode = (TabNode) selectedNode;
				if (tabNode.getParent() == null)
					continue;
				editorReferencesToClose.add(tabNode.getEditorReference());
			}
			if (selectedNode instanceof GroupNode g) {
				foldersToDelete.add(g.getFolderId());
			}
			if (selectedNode instanceof com.abapblog.verticaltabs.tree.nodes.ClosedTabNode c) {
				// a row without editor: remove it from the panel; the file itself is not touched
				WorkspaceService.get().model().forgetTab(c.getKey());
			}
			if (selectedNode instanceof ProjectNode) {
				addScripts((ITreeNode) selectedNode, editorReferencesToClose);
			}
		}
		DiskSyncUi.sync(() -> {
			for (String id : foldersToDelete) {
				WorkspaceService.get().model().deleteFolder(id);
			}
		});
		if (editorReferencesToClose.size() > 0)
			CloseEditor.closeEditors(
					editorReferencesToClose.toArray(new IEditorReference[editorReferencesToClose.size()]));
		TreeContentProvider.refreshTree();
		return null;
	}

	/** A project row holds scripts (and, in principle, further rows). */
	private static void addScripts(ITreeNode folder, List<IEditorReference> into) {
		for (ITreeNode child : folder.getChildren()) {
			if (child instanceof TabNode tab) {
				into.add(tab.getEditorReference());
			} else {
				addScripts(child, into);
			}
		}
	}

	@Override
	public boolean isEnabled() {
		// TODO Auto-generated method stub
		return true;
	}

	@Override
	public boolean isHandled() {
		// TODO Auto-generated method stub
		return true;
	}

	@Override
	public void removeHandlerListener(IHandlerListener handlerListener) {
		// TODO Auto-generated method stub

	}

}
