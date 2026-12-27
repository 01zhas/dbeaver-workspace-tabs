package com.abapblog.verticaltabs.workspace;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IDocumentListener;
import org.eclipse.jface.text.DocumentEvent;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IEditorReference;
import org.eclipse.ui.IFileEditorInput;
import org.eclipse.ui.texteditor.ITextEditor;

import com.abapblog.verticaltabs.Activator;
import com.abapblog.verticaltabs.workspace.SearchIndex.Match;
import com.abapblog.verticaltabs.workspace.WorkspaceStore.LoadResult;

/**
 * Owns the workspace model and search index for the running workbench: loads
 * and saves state, follows editor documents (debounced, UI thread only) and
 * reads closed/unloaded scripts from disk in a background job. It never
 * activates an editor, runs SQL or touches a database connection.
 */
public final class WorkspaceService {
	private static final int TEXT_DEBOUNCE_MS = 300;
	private static final int SAVE_DEBOUNCE_MS = 1000;
	private static WorkspaceService instance;

	private final WorkspaceModel model = new WorkspaceModel();
	private final SearchIndex index = new SearchIndex();
	private final LoadResult loadResult;
	private final Path stateDir;

	private static final class Tracked {
		final IDocument document;
		final IDocumentListener listener;

		Tracked(IDocument d, IDocumentListener l) {
			document = d;
			listener = l;
		}
	}

	private final Map<String, Tracked> tracked = new HashMap<>();
	private final Set<String> pendingText = new HashSet<>();
	private final Set<String> pendingDisk = java.util.concurrent.ConcurrentHashMap.newKeySet();
	private final Map<String, IFile> diskFiles = new java.util.concurrent.ConcurrentHashMap<>();
	private boolean textScheduled;
	private boolean saveScheduled;
	private boolean disposed;
	private Runnable searchDataChanged = () -> {
	};

	// current search state (UI thread)
	private String query = "";
	private Map<String, Match> matches = Map.of();

	public static synchronized WorkspaceService get() {
		if (instance == null) {
			instance = new WorkspaceService();
		}
		return instance;
	}

	private final org.eclipse.core.resources.IResourceChangeListener resourceSync;

	private WorkspaceService() {
		stateDir = Path.of(Activator.getDefault().getStateLocation().toOSString());
		loadResult = WorkspaceStore.load(stateDir, model);
		model.addListener((containers, structural) -> scheduleSave());
		Diagnostics.startIfEnabled(stateDir);
		resourceSync = new com.abapblog.verticaltabs.tree.ResourceSync();
		org.eclipse.core.resources.ResourcesPlugin.getWorkspace().addResourceChangeListener(resourceSync,
				org.eclipse.core.resources.IResourceChangeEvent.POST_CHANGE);
		com.abapblog.verticaltabs.tree.ResourceSync.scheduleImport(3000); // scripts found in Scripts subfolders
		ScriptsWatcher.start();
		installConsoleRescue(0);
	}

	/** Waits (a few seconds at most) for the workbench, then keeps the text of consoles that are closed. */
	private static void installConsoleRescue(int attempt) {
		org.eclipse.swt.widgets.Display d = org.eclipse.swt.widgets.Display.getDefault();
		d.asyncExec(() -> {
			if (org.eclipse.ui.PlatformUI.isWorkbenchRunning() && org.eclipse.ui.PlatformUI.getWorkbench()
					.getWorkbenchWindowCount() > 0) {
				try {
					ConsoleRescue.install();
					com.abapblog.verticaltabs.handlers.SaveConsole.installMenuHooks();
				} catch (LinkageError | RuntimeException e) {
					// no DBeaver: no consoles
				}
			} else if (attempt < 30) {
				d.timerExec(1000, () -> installConsoleRescue(attempt + 1));
			}
		});
	}

	public WorkspaceModel model() {
		return model;
	}

	public SearchIndex index() {
		return index;
	}

	public LoadResult loadResult() {
		return loadResult;
	}

	/** Called when indexed text changed while a search is active. */
	public void setSearchDataChanged(Runnable r) {
		searchDataChanged = r == null ? () -> {
		} : r;
	}

	// ------------------------------------------------------------ tab events

	public void registerTab(String key, IEditorReference ref) {
		boolean isNew = model.tab(key) == null;
		model.ensureTab(key);
		if (isNew && key.startsWith(EditorKey.MEM)) {
			fileConsole(key);
		}
		updateMeta(key, ref);
		attach(key, ref);
	}

	/** A SQL console has no file, so no place on disk: the panel lists it under the active project. */
	private void fileConsole(String key) {
		try {
			String active = NewScript.activeFolder();
			if (active != null && model.hasFolder(active) && !model.folder(active).archived()) {
				model.placeQuietly(java.util.List.of(WorkspaceModel.Item.tab(key)), active);
			}
		} catch (LinkageError | RuntimeException e) {
			// no project to file it under: it stays at the top
		}
	}

	/** Refreshes name and connection in the index (cheap, in-memory only). */
	public void updateMeta(String key, IEditorReference ref) {
		String conn = "";
		try {
			conn = DbeaverBridge.connectionName(ref.getEditorInput());
		} catch (Exception e) {
			// editor input not available yet: leave blank
		}
		index.put(key, ref.getTitle(), conn);
	}

	public void unregisterTab(String key) {
		detach(key);
		index.remove(key);
		pendingText.remove(key);
		pendingDisk.remove(key);
		diskFiles.remove(key);
	}

	public void rekey(String oldKey, String newKey) {
		if (oldKey.equals(newKey)) {
			return;
		}
		moveState(oldKey, newKey);
		model.renameTabKey(oldKey, newKey);
	}

	/** Files were renamed or moved: their entries follow, open or not. */
	public void rekeyAll(Map<String, String> renames) {
		renames.forEach(this::moveState);
		model.renameTabKeys(renames);
	}

	private void moveState(String oldKey, String newKey) {
		detach(oldKey);
		index.rename(oldKey, newKey);
		String pending = pendingRenames.remove(oldKey);
		if (pending != null) {
			pendingRenames.put(newKey, pending);
		}
	}

	private final Map<String, String> pendingRenames = new HashMap<>();

	/** A rename waits for the editor to be saved (a file move would discard unsaved text). */
	public void setPendingRename(String key, String fileName) {
		pendingRenames.put(key, fileName);
	}

	public String takePendingRename(String key) {
		return pendingRenames.remove(key);
	}

	public boolean hasPendingRename(String key) {
		return pendingRenames.containsKey(key);
	}

	public int trackedCount() {
		return tracked.size();
	}

	public IDocument documentFor(String key) {
		Tracked t = tracked.get(key);
		return t == null ? null : t.document;
	}

	public String displayName(String key, String fallback) {
		WorkspaceModel.TabInfo t = model.tab(key);
		return t != null && t.alias() != null ? t.alias() : fallback;
	}

	// ------------------------------------------------------------- documents

	/** Attach to the live document if the editor is already instantiated; never instantiates it. */
	public void attach(String key, IEditorReference ref) {
		if (tracked.containsKey(key)) {
			return;
		}
		IDocument doc = null;
		try {
			if (ref.getPart(false) instanceof ITextEditor te && te.getDocumentProvider() != null) {
				doc = te.getDocumentProvider().getDocument(te.getEditorInput());
			}
		} catch (RuntimeException e) {
			doc = null;
		}
		if (doc == null) {
			queueDiskRead(key, ref);
			return;
		}
		IDocumentListener l = new IDocumentListener() {
			@Override
			public void documentAboutToBeChanged(DocumentEvent event) {
			}

			@Override
			public void documentChanged(DocumentEvent event) {
				pendingText.add(key);
				scheduleTextFlush();
			}
		};
		doc.addDocumentListener(l);
		tracked.put(key, new Tracked(doc, l));
		pendingText.add(key);
		pendingDisk.remove(key);
		scheduleTextFlush();
	}

	public void detachDocument(String key) {
		detach(key);
	}

	private void detach(String key) {
		Tracked t = tracked.remove(key);
		if (t != null) {
			t.document.removeDocumentListener(t.listener);
		}
	}

	private void scheduleTextFlush() {
		if (textScheduled || disposed) {
			return;
		}
		textScheduled = true;
		Display.getDefault().timerExec(TEXT_DEBOUNCE_MS, () -> {
			textScheduled = false;
			if (disposed) {
				return;
			}
			flushText();
		});
	}

	/** Copies changed document text into the index. UI thread. */
	public void flushText() {
		if (pendingText.isEmpty()) {
			return;
		}
		for (String key : new ArrayList<>(pendingText)) {
			Tracked t = tracked.get(key);
			if (t != null) {
				index.putText(key, t.document.get());
			}
		}
		pendingText.clear();
		if (!query.isEmpty()) {
			searchDataChanged.run();
		}
	}

	private void queueDiskRead(String key, IEditorReference ref) {
		if (index.hasText(key) || diskFiles.containsKey(key)) {
			return;
		}
		try {
			IEditorInput in = ref.getEditorInput();
			if (in instanceof IFileEditorInput f && f.getFile() != null) {
				diskFiles.put(key, f.getFile());
				pendingDisk.add(key);
				diskJob.schedule(150);
			}
		} catch (Exception e) {
			// not loadable: the script simply is not content-searchable until opened
		}
	}

	private final Job diskJob = new Job("Index workspace scripts") {
		@Override
		protected IStatus run(IProgressMonitor monitor) {
			Map<String, String> loaded = new HashMap<>();
			List<String> keys = new ArrayList<>(pendingDisk);
			Map<String, IFile> files = new HashMap<>(diskFiles);
			for (String key : keys) {
				if (monitor.isCanceled()) {
					return Status.CANCEL_STATUS;
				}
				IFile f = files.get(key);
				if (f == null || !f.isAccessible()) {
					continue;
				}
				try (InputStream in = f.getContents(); Reader r = new InputStreamReader(in, f.getCharset())) {
					char[] buf = new char[SearchIndex.MAX_INDEXED_CHARS];
					int n = 0;
					int c;
					while (n < buf.length && (c = r.read(buf, n, buf.length - n)) > 0) {
						n += c;
					}
					loaded.put(key, new String(buf, 0, n));
				} catch (Exception e) {
					// unreadable script: skip
				}
			}
			Display.getDefault().asyncExec(() -> {
				if (disposed) {
					return;
				}
				for (Map.Entry<String, String> e : loaded.entrySet()) {
					pendingDisk.remove(e.getKey());
					if (!tracked.containsKey(e.getKey())) { // the live document wins over disk
						index.putText(e.getKey(), e.getValue());
					}
				}
				if (!query.isEmpty()) {
					searchDataChanged.run();
				}
			});
			return Status.OK_STATUS;
		}
	};

	{
		diskJob.setSystem(true);
		diskJob.setPriority(Job.DECORATE);
	}

	// ---------------------------------------------------------------- search

	public String query() {
		return query;
	}

	/** Runs the search synchronously (in-memory); returns the number of matching scripts. */
	public int runSearch(String text) {
		flushText();
		query = text == null ? "" : text.trim();
		if (query.isEmpty()) {
			matches = Map.of();
			return 0;
		}
		Map<String, Match> result = new HashMap<>();
		for (Match m : index.search(query, k -> displayName(k, nameInIndex(k)), k -> {
			WorkspaceModel.TabInfo t = model.tab(k);
			return t == null ? "" : model.pathString(t.container());
		})) {
			result.put(m.key(), m);
		}
		matches = result;
		return result.size();
	}

	private String nameInIndex(String key) {
		return nameCache.getOrDefault(key, "");
	}

	private final Map<String, String> nameCache = new HashMap<>();

	/** Keeps the label used for searching in step with the tab title. */
	public void setTitle(String key, String title) {
		nameCache.put(key, title == null ? "" : title);
	}

	public Match matchFor(String key) {
		return matches.get(key);
	}

	public boolean isSearching() {
		return !query.isEmpty();
	}

	// ----------------------------------------------------------- persistence

	private void scheduleSave() {
		if (saveScheduled || disposed) {
			return;
		}
		saveScheduled = true;
		Display d = Display.getDefault();
		d.timerExec(SAVE_DEBOUNCE_MS, () -> {
			saveScheduled = false;
			if (!disposed) {
				saveAsync();
			}
		});
	}

	public void requestSave() {
		scheduleSave();
	}

	private void saveAsync() {
		byte[] snapshot = WorkspaceStore.snapshot(model);
		Job job = new Job("Save workspace tabs") {
			@Override
			protected IStatus run(IProgressMonitor monitor) {
				try {
					WorkspaceStore.write(stateDir, snapshot);
				} catch (Exception e) {
					return new Status(IStatus.WARNING, Activator.PLUGIN_ID, "Could not save workspace tabs state");
				}
				return Status.OK_STATUS;
			}
		};
		job.setSystem(true);
		job.schedule();
	}

	/** Final save on shutdown: synchronous, tiny file. */
	public void dispose() {
		if (disposed) {
			return;
		}
		try {
			WorkspaceStore.write(stateDir, WorkspaceStore.snapshot(model));
		} catch (Exception e) {
			// nothing more can be done at shutdown
		}
		disposed = true;
		org.eclipse.core.resources.ResourcesPlugin.getWorkspace().removeResourceChangeListener(resourceSync);
		diskJob.cancel();
		for (String key : new ArrayList<>(tracked.keySet())) {
			detach(key);
		}
	}

	/** First lines of a document without copying all of it. UI thread. */
	public static String firstLines(IDocument doc, int maxLines, int maxChars) {
		try {
			int lines = Math.min(doc.getNumberOfLines(), maxLines);
			int end = lines >= doc.getNumberOfLines() ? doc.getLength()
					: doc.getLineOffset(lines);
			return doc.get(0, Math.min(end, maxChars));
		} catch (BadLocationException e) {
			return "";
		}
	}

	/** Editor part of a reference if it is already loaded; never loads it. */
	public static IEditorPart loadedPart(IEditorReference ref) {
		return ref.getPart(false) instanceof IEditorPart p ? p : null;
	}
}
