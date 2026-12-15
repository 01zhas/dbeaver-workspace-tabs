package com.abapblog.verticaltabs.tree.nodes;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.Path;
import org.eclipse.swt.graphics.Image;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.ide.IDE;
import org.eclipse.ui.model.WorkbenchLabelProvider;

import com.abapblog.verticaltabs.workspace.EditorKey;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

/**
 * A script of a closed folder: listed in the panel like any script, but with no editor. It lives in the
 * WorkspaceModel (flag "closed"), so it survives a restart. Opening it creates the editor and turns it back into
 * a normal {@link TabNode}.
 */
public class ClosedTabNode extends TreeNode {
	private static WorkbenchLabelProvider labels;
	private final String key;
	private final IFile file;

	public ClosedTabNode(String key, IFile file) {
		super(titleOf(key, file), imageOf(file), file.getFullPath().toString());
		this.key = key;
		this.file = file;
		setProjectName(file.getProject().getName());
		setPath(file.getFullPath().toString());
	}

	/** The file behind a persistent key, or null for keys that are not workspace files. */
	public static IFile fileOf(String key) {
		if (key == null || !key.startsWith(EditorKey.FILE) || key.endsWith(EditorKey.SPLIT)) {
			return null;
		}
		Path path = new Path(key.substring(EditorKey.FILE.length()));
		return path.segmentCount() < 2 ? null : ResourcesPlugin.getWorkspace().getRoot().getFile(path);
	}

	private static String titleOf(String key, IFile file) {
		var info = WorkspaceService.get().model().tab(key);
		return info != null && info.alias() != null ? info.alias() : file.getName();
	}

	private static Image imageOf(IFile file) {
		if (labels == null) {
			labels = new WorkbenchLabelProvider();
		}
		return labels.getImage(file);
	}

	public String getKey() {
		return key;
	}

	public IFile getFile() {
		return file;
	}

	@Override
	public NodeType getNodeType() {
		return NodeType.CLOSED_TAB;
	}

	@Override
	public boolean isOpenable() {
		return true;
	}

	@Override
	public boolean isExpandable() {
		return false;
	}

	@Override
	public boolean isPinable() {
		return false;
	}

	@Override
	public <T> T getAdapter(Class<T> adapter) {
		return null;
	}

	/** Opens the file in the editor its type uses; the new editor replaces this row. */
	@Override
	public void open() {
		open(true);
	}

	public void open(boolean activate) {
		IWorkbenchPage page = PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
		if (page == null || !file.exists()) {
			return;
		}
		try {
			IDE.openEditor(page, file, activate);
		} catch (Exception e) {
			e.printStackTrace();
		}
	}
}
