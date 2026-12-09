package com.abapblog.verticaltabs.workspace;

import java.util.UUID;

import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IFileEditorInput;
import org.eclipse.ui.ide.FileStoreEditorInput;

/**
 * Stable editor identity. Display names change on rename, so tabs are tracked
 * by what the editor edits: the workspace path of a file or the URI of an
 * external file. Editors without a file (SQL consoles) get a memory key that
 * lives as long as their tab; only file keys survive a restart.
 */
public final class EditorKey {
	public static final String FILE = "file:";
	public static final String URI = "uri:";
	public static final String MEM = "mem:";
	/** Suffix of the clone of a split editor: a view of the same file, not an identity of its own. */
	public static final String SPLIT = "#split";

	private EditorKey() {
	}

	/** Persistent key for a file-backed input, or null when there is none. */
	public static String of(IEditorInput input) {
		if (input instanceof IFileEditorInput f && f.getFile() != null) {
			return FILE + f.getFile().getFullPath().toString();
		}
		if (input instanceof FileStoreEditorInput s && s.getURI() != null) {
			return URI + s.getURI();
		}
		return null;
	}

	public static String newMemoryKey() {
		return MEM + UUID.randomUUID();
	}

	/** Keys that mean the same thing after a restart. */
	public static boolean isPersistent(String key) {
		return !key.startsWith(MEM) && !key.endsWith(SPLIT);
	}
}
