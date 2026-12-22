package com.abapblog.verticaltabs.handlers;

import java.util.function.Supplier;

import com.abapblog.verticaltabs.tree.TreeContentProvider;
import com.abapblog.verticaltabs.tree.nodes.NodesFactory;
import com.abapblog.verticaltabs.tree.nodes.TabNode;
import com.abapblog.verticaltabs.workspace.DiskSync;

/** Connects {@link DiskSync} to the panel: which scripts are open or have unsaved text. */
public final class DiskSyncUi {
	private DiskSyncUi() {
	}

	public static boolean dirty(String key) {
		NodesFactory nodes = TreeContentProvider.getNodesFactory();
		TabNode t = nodes == null ? null : nodes.getTabNodeByKey(key);
		return t != null && t.isDirtyEditor();
	}

	public static boolean open(String key) {
		NodesFactory nodes = TreeContentProvider.getNodesFactory();
		return nodes != null && nodes.getTabNodeByKey(key) != null;
	}

	/** Runs a user's model change, then moves the files of the scripts whose folder path changed. */
	public static <T> T sync(Supplier<T> change) {
		return DiskSync.syncAfter(change, DiskSyncUi::dirty);
	}

	public static void sync(Runnable change) {
		sync(() -> {
			change.run();
			return null;
		});
	}
}
