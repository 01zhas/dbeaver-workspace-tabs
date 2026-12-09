package com.abapblog.verticaltabs.workspace;

import org.eclipse.ui.IEditorInput;

/**
 * Optional DBeaver integration. Reads only what DBeaver already holds in memory
 * (the connection configured for a script): it never connects, never asks for
 * metadata. Without DBeaver the plug-in still works and shows no connection.
 */
final class DbeaverBridge {
	private DbeaverBridge() {
	}

	/** Connection name of a script, or "" if none or DBeaver is absent. */
	static String connectionName(IEditorInput input) {
		try {
			return Impl.name(input);
		} catch (LinkageError | RuntimeException e) {
			return "";
		}
	}

	private static final class Impl {
		static String name(IEditorInput input) {
			var container = org.jkiss.dbeaver.ui.editors.EditorUtils.getInputDataSource(input);
			return container == null || container.getName() == null ? "" : container.getName();
		}
	}
}
