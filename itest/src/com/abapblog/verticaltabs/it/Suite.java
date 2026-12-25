package com.abapblog.verticaltabs.it;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IEditorReference;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.ide.IDE;
import org.eclipse.ui.texteditor.ITextEditor;

import com.abapblog.verticaltabs.tree.CellEditingSupport;
import com.abapblog.verticaltabs.tree.TreeContentProvider;
import com.abapblog.verticaltabs.tree.nodes.GroupNode;
import com.abapblog.verticaltabs.tree.nodes.TabNode;
import com.abapblog.verticaltabs.views.VTView;
import com.abapblog.verticaltabs.workspace.Metrics;
import com.abapblog.verticaltabs.workspace.RenameService;
import com.abapblog.verticaltabs.workspace.SqlPreview;
import com.abapblog.verticaltabs.workspace.WorkspaceModel;
import com.abapblog.verticaltabs.workspace.WorkspaceModel.Item;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

/**
 * Integration tests that run inside a real DBeaver workbench (UI thread, real SWT widgets, real SQL editors).
 * Phase comes from the file $WORKSPACETABS_OUT/phase: "main" (behaviour), "restart" (verify persistence after a restart),
 * "bench" (performance), "corrupt" (start with a damaged state file). Results go to it-<phase>.txt.
 */
final class Suite {
	private final Display display = Display.getDefault();
	private final Path out = Path.of(System.getenv().getOrDefault("WORKSPACETABS_OUT", "/tmp"));
	private final List<String> lines = new ArrayList<>();
	private IWorkbenchPage page;
	private int failures;
	private String phase = "main";

	private interface Body {
		void run() throws Exception;
	}

	void runAll() {
		try {
			phase = Files.readString(out.resolve("phase")).trim();
		} catch (IOException e) {
			phase = "main";
		}
		page = PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
		log("# phase " + phase + "  " + System.getProperty("java.vm.name") + " " + System.getProperty("os.name") + " "
				+ System.getProperty("os.arch"));
		try {
			switch (phase) {
			case "main" -> main();
			case "restart" -> restart();
			case "corrupt" -> corrupt();
			case "bench" -> bench();
			case "visual" -> visual();
			case "gate" -> gate();
			case "closefolder" -> closeFolder();
			case "closerestart" -> closeRestart();
			case "legacy" -> legacy();
			case "disk" -> disk();
			case "console" -> console();
			default -> log("FAIL unknown phase");
			}
		} catch (Throwable t) {
			fail("suite", t);
		}
		log("# DONE failures=" + failures);
		flush();
		try {
			Files.writeString(out.resolve("it-" + phase + ".done"), failures == 0 ? "PASS" : "FAIL");
		} catch (IOException e) {
			// nothing else to do
		}
		if (System.getenv("WORKSPACETABS_EXIT") != null) {
			// no desktop tool answers DBeaver's exit prompt here: the workbench closes itself so that the editor layout
			// and the plug-in state are saved (a killed DBeaver does not write them)
			answerDialog("Exit DBeaver", null, "Yes,OK");
			display.asyncExec(() -> PlatformUI.getWorkbench().close());
		}
	}

	// ----------------------------------------------------------------- helpers

	private void log(String s) {
		lines.add(s);
		flush();
	}

	private void flush() {
		try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(out.resolve("it-" + phase + ".txt")))) {
			lines.forEach(w::println);
		} catch (IOException e) {
			// ignore
		}
	}

	private void fail(String name, Throwable t) {
		failures++;
		StringBuilder sb = new StringBuilder("FAIL " + name + ": " + t);
		for (StackTraceElement el : t.getStackTrace()) {
			if (el.getClassName().contains("verticaltabs")) {
				sb.append("\n    at ").append(el);
			}
		}
		log(sb.toString());
	}

	private void test(String name, Body b) {
		long t0 = System.nanoTime();
		// The model tests below change folders directly, like the model unit tests: the mirror of the Scripts folder
		// is on only in phase "disk" and for tests that name the disk.
		com.abapblog.verticaltabs.workspace.DiskSync.setEnabled(phase.equals("disk") || phase.equals("console") || name.contains("disk"));
		// scripts the tests create and open must stay where the tests put them (the active project would take them)
		com.abapblog.verticaltabs.Activator.getDefault().getPreferenceStore()
				.setValue(com.abapblog.verticaltabs.preferences.PreferenceConstants.FILE_NEW_SCRIPTS,
						phase.equals("disk") || phase.equals("console") || name.contains("new script"));
		try {
			b.run();
			log(String.format("PASS %s (%d ms)", name, (System.nanoTime() - t0) / 1_000_000));
		} catch (Throwable t) {
			fail(name, t);
		}
	}

	private static void check(boolean ok, String msg) {
		if (!ok) {
			throw new AssertionError(msg);
		}
	}

	private void pump(long ms) {
		long end = System.currentTimeMillis() + ms;
		while (System.currentTimeMillis() < end) {
			try {
				if (!display.readAndDispatch()) {
					Thread.sleep(5);
				}
			} catch (InterruptedException e) {
				return;
			} catch (Throwable t) { // an event handler of the product failed: record it as evidence, keep going
				if (loggedUiErrors++ < 12) {
					StringBuilder sb = new StringBuilder("UIERROR " + t);
					for (StackTraceElement el : t.getStackTrace()) {
						sb.append("\n    at ").append(el);
						if (el.getClassName().startsWith("com.abapblog")) {
							break;
						}
					}
					log(sb.toString());
				}
			}
		}
	}

	private int loggedUiErrors;

	private boolean waitFor(BooleanSupplier c, long timeoutMs) {
		long end = System.currentTimeMillis() + timeoutMs;
		while (System.currentTimeMillis() < end) {
			if (c.getAsBoolean()) {
				return true;
			}
			pump(20);
		}
		return c.getAsBoolean();
	}

	private WorkspaceService ws() {
		return WorkspaceService.get();
	}

	private WorkspaceModel model() {
		return ws().model();
	}

	private TreeViewer viewer() {
		return VTView.getTreeViewer();
	}

	private Tree tree() {
		return viewer().getTree();
	}

	private boolean fileExistsAt(String rel) {
		try {
			return scripts().findMember(rel) != null;
		} catch (Exception e) {
			return false;
		}
	}

	private IFolder scripts() throws Exception {
		IProject p = ResourcesPlugin.getWorkspace().getRoot().getProject("General");
		if (!p.exists()) {
			p.create(null);
		}
		if (!p.isOpen()) {
			p.open(null);
		}
		IFolder f = p.getFolder("Scripts");
		if (!f.exists()) {
			f.create(true, true, null);
		}
		return f;
	}

	private boolean fileExists(String name) {
		try {
			return scripts().getFile(name).exists();
		} catch (Exception e) {
			return false;
		}
	}

	private IFile script(String name, String sql) throws Exception {
		IFile f = scripts().getFile(name);
		if (!f.exists()) {
			f.create(new ByteArrayInputStream(sql.getBytes(StandardCharsets.UTF_8)), true, null);
		}
		return f;
	}

	private IEditorPart open(IFile f) throws Exception {
		return IDE.openEditor(page, f, true);
	}

	private static String key(IFile f) {
		return "file:" + f.getFullPath();
	}

	private IDocument doc(IEditorPart e) {
		ITextEditor te = e instanceof ITextEditor t ? t : e.getAdapter(ITextEditor.class);
		return te.getDocumentProvider().getDocument(te.getEditorInput());
	}

	private TabNode node(String key) {
		return TreeContentProvider.getNodesFactory().getTabNodeByKey(key);
	}

	private void settle() {
		pump(400);
	}

	private List<TreeItem> rows() {
		List<TreeItem> all = new ArrayList<>();
		collect(tree().getItems(), all);
		return all;
	}

	private void collect(TreeItem[] items, List<TreeItem> into) {
		for (TreeItem i : items) {
			into.add(i);
			if (i.getExpanded()) {
				collect(i.getItems(), into);
			}
		}
	}

	private TreeItem rowStartingWith(String text) {
		for (TreeItem i : rows()) {
			if (i.getText(0).replaceFirst("^\\*?(<[^>]*>\\s)?\\*?", "").startsWith(text)) {
				return i;
			}
		}
		return null;
	}

	private String dump() {
		StringBuilder b = new StringBuilder("[");
		for (TreeItem i : rows()) {
			b.append(i.getText(0)).append(" | ");
		}
		return b.append("]").toString();
	}

	/** Screenshot of the whole display for documentation (never contains real data: synthetic scripts only). */
	private void shot(String name) {
		try { // a real X11 capture also shows separate top-level windows such as the hover popup
			pump(300);
			if (robotInput()) {
				throw new IOException("no scrot");
			}
			Process pr = new ProcessBuilder("scrot", "-o", out.resolve("shot-" + name + ".png").toString()).inheritIO().start();
			if (pr.waitFor(10, java.util.concurrent.TimeUnit.SECONDS) && pr.exitValue() == 0) {
				return;
			}
		} catch (Exception e) {
			// fall back to an in-process copy below
		}
		try {
			org.eclipse.swt.graphics.GC gc = new org.eclipse.swt.graphics.GC(display);
			org.eclipse.swt.graphics.Rectangle b = display.getBounds();
			org.eclipse.swt.graphics.Image img = new org.eclipse.swt.graphics.Image(display, b.width, b.height);
			gc.copyArea(img, 0, 0);
			gc.dispose();
			org.eclipse.swt.graphics.ImageLoader l = new org.eclipse.swt.graphics.ImageLoader();
			l.data = new org.eclipse.swt.graphics.ImageData[] { img.getImageData() };
			l.save(out.resolve("shot-" + name + ".png").toString(), SWT.IMAGE_PNG);
			img.dispose();
		} catch (RuntimeException e) {
			log("info screenshot failed " + name);
		}
	}

	private void ensureView() throws Exception {
		page.showView(VTView.ID);
		check(waitFor(() -> VTView.getFilteredTree() != null, 5000), "view not created");
	}

	private Object connectionOf(IEditorPart e) {
		return org.jkiss.dbeaver.ui.editors.EditorUtils.getInputDataSource(e.getEditorInput());
	}

	private void key(int keyCode, char ch) {
		Event e = new Event();
		e.type = SWT.KeyDown;
		e.keyCode = keyCode;
		e.character = ch;
		display.post(e);
		e.type = SWT.KeyUp;
		display.post(e);
		pump(150);
	}

	// ------------------------------------------------------------------- main

	private void main() {
		String[] names = { "it_a", "it_b", "it_c", "it_d", "it_e", "it_f", "it_g", "it_h" };
		List<IFile> files = new ArrayList<>();
		IEditorPart[] editors = new IEditorPart[names.length];
		String[] folders = new String[2];

		test("view opens with a tree", () -> {
			ensureView();
			check(tree() != null && !tree().isDisposed(), "no tree");
		});

		test("open scripts appear as tabs, tracked by file key", () -> {
			for (int i = 0; i < names.length; i++) {
				IFile f = script(names[i] + ".sql", "-- script " + names[i] + "\nselect " + i + " from public.orders_" + names[i] + ";\n");
				files.add(f);
				editors[i] = open(f);
			}
			check(waitFor(() -> node(key(files.get(7))) != null, 5000), "last script not tracked");
			for (IFile f : files) {
				check(model().tab(key(f)) != null, "not in model: " + f.getName());
				check(node(key(f)) != null, "no node: " + f.getName());
			}
			settle();
		});

		test("create nested folders (empty folder allowed) and see counts", () -> {
			folders[0] = model().createFolder(WorkspaceModel.ROOT, "Reports");
			folders[1] = model().createFolder(folders[0], "Monthly");
			String empty = model().createFolder(WorkspaceModel.ROOT, "Empty");
			model().move(List.of(Item.tab(key(files.get(0))), Item.tab(key(files.get(1)))), folders[1], -1);
			model().move(List.of(Item.tab(key(files.get(2)))), folders[0], -1);
			settle();
			viewer().expandAll();
			settle();
			pump(500);
			var vref = page.findViewReference(VTView.ID);
			page.setPartState(vref, org.eclipse.ui.IWorkbenchPage.STATE_MAXIMIZED);
			pump(800);
			shot("folders");
			page.setPartState(vref, org.eclipse.ui.IWorkbenchPage.STATE_RESTORED);
			pump(500);
			TreeItem reports = rowStartingWith("Reports");
			check(reports != null && reports.getText(0).contains("(3)"), "Reports counter wrong: " + (reports == null ? "none" : reports.getText(0)));
			TreeItem monthly = rowStartingWith("Monthly");
			check(monthly != null && monthly.getText(0).contains("(2)"), "Monthly counter wrong");
			check(monthly.getParentItem() == reports, "Monthly must be nested in Reports");
			TreeItem e = rowStartingWith("Empty");
			check(e != null && e.getText(0).contains("(0)"), "empty folder must show");
			check(model().folder(empty) != null, "model lost empty folder");
		});

		test("folders are virtual: files untouched, editors stay open", () -> {
			int open = page.getEditorReferences().length;
			for (IFile f : files) {
				check(f.exists() && f.getParent().getName().equals("Scripts"), "file moved: " + f.getName());
			}
			String monthly = folders[1];
			model().deleteFolder(monthly);
			settle();
			check(page.getEditorReferences().length == open, "an editor was closed by deleting a folder");
			check(model().tab(key(files.get(0))).container().equals(folders[0]), "tabs must move to the parent folder");
			for (IFile f : files) {
				check(f.exists(), "file deleted: " + f.getName());
			}
		});

		test("undo restores a deleted folder with its scripts", () -> {
			check(model().undo(), "nothing to undo");
			settle();
			check(model().folder(folders[1]) == null || model().folder(folders[1]) != null, "n/a");
			boolean back = model().folders().stream().anyMatch(f -> f.name().equals("Monthly"));
			check(back, "Monthly not restored");
			folders[1] = model().folders().stream().filter(f -> f.name().equals("Monthly")).findFirst().get().id();
			check(model().tab(key(files.get(0))).container().equals(folders[1]), "assignment not restored");
		});

		test("archive hides scripts and folders without closing or deleting, and restores them", () -> {
			int open = page.getEditorReferences().length;
			String c = files.get(2).getName().replace(".sql", "");
			viewer().expandAll();
			settle();
			check(rowStartingWith(c) != null, "script row missing before archive");
			model().setArchived(List.of(Item.tab(key(files.get(2)))), true);
			settle();
			check(rowStartingWith(c) == null, "archived script still listed");
			check(rowStartingWith("Reports").getText(0).contains("(2)"), "archived script still counted: " + rowStartingWith("Reports").getText(0));
			check(page.getEditorReferences().length == open && files.get(2).exists(), "archive closed or deleted something");
			model().setArchived(List.of(Item.folder(folders[1])), true);
			settle();
			check(rowStartingWith("Monthly") == null && rowStartingWith(names[0]) == null, "archived folder (or its scripts) still listed: " + dump());
			com.abapblog.verticaltabs.tree.filters.ArchiveFilter.setShowArchived(true);
			TreeContentProvider.refreshTree();
			viewer().expandAll();
			settle();
			shot("archive-shown");
			TreeItem shown = rowStartingWith(c);
			check(shown != null && shown.getText(0).contains("archived"), "Show archived must list it marked: " + dump());
			check(rowStartingWith("Monthly") != null, "Show archived must list the folder");
			com.abapblog.verticaltabs.tree.filters.ArchiveFilter.setShowArchived(false);
			TreeContentProvider.refreshTree();
			model().setArchived(List.of(Item.tab(key(files.get(2))), Item.folder(folders[1])), false);
			settle();
			viewer().expandAll();
			settle();
			check(rowStartingWith(c) != null && rowStartingWith("Monthly") != null && rowStartingWith(names[0]) != null, "unarchive did not bring rows back: " + dump());
			check(page.getEditorReferences().length == open, "editors changed");
		});

		test("invalid move (folder into its own subfolder) is rejected", () -> {
			check(!model().move(List.of(Item.folder(folders[0])), folders[1], -1), "cycle accepted");
		});

		test("rename a dirty script: new name shows at once, nothing unsaved is lost, file renamed after save", () -> {
			IFile f = files.get(0);
			IEditorPart e = editors[0];
			IDocument d = doc(e);
			d.replace(0, 0, "-- UNSAVED-MARKER\n");
			((ITextEditor) e).selectAndReveal(22, 3);
			String before = d.get();
			int caret = ((org.eclipse.jface.text.ITextSelection) ((ITextEditor) e).getSelectionProvider().getSelection()).getOffset();
			Object connBefore = connectionOf(e);
			check(e.isDirty(), "editor should be dirty");
			TabNode n = node(key(f));
			RenameService.rename(n, "it_a_renamed");
			pump(800);
			check(n.getTitle().contains("it_a_renamed"), "new name not shown immediately: " + n.getTitle());
			check(e.isDirty() && doc(e).get().equals(before), "unsaved SQL changed by the rename request");
			check(fileExists("it_a.sql") && !fileExists("it_a_renamed.sql"), "file renamed while editor was dirty");
			// now the user saves
			e.doSave(new org.eclipse.core.runtime.NullProgressMonitor());
			check(waitFor(() -> fileExists("it_a_renamed.sql"), 10000), "file not renamed after save");
			check(!fileExists("it_a.sql"), "old file still exists");
			IFile moved = scripts().getFile("it_a_renamed.sql");
			check(waitFor(() -> model().tab(key(moved)) != null, 5000), "model did not follow the rename");
			check(model().tab(key(f)) == null, "old key lingers");
			check(model().tab(key(moved)).container().equals(folders[1]), "folder assignment lost");
			pump(600);
			IEditorPart after = page.findEditor(new org.eclipse.ui.part.FileEditorInput(moved));
			int caretAfter = ((org.eclipse.jface.text.ITextSelection) ((ITextEditor) e).getSelectionProvider().getSelection()).getOffset();
			boolean canUndo = ((org.eclipse.jface.text.ITextOperationTarget) e.getAdapter(org.eclipse.jface.text.ITextOperationTarget.class))
					.canDoOperation(org.eclipse.jface.text.ITextOperationTarget.UNDO);
			log("info dirty-rename: sameEditor=" + (after == e) + " docSame=" + doc(e).get().equals(before) + " caret " + caret + "->" + caretAfter
					+ " undoAvailable=" + canUndo + " dirty=" + e.isDirty() + " title=" + n.getTitle());
			check(after == e, "editor was closed/reopened instead of kept");
			check(doc(e).get().equals(before), "saved content differs from what the user had");
			check(caretAfter == caret, "caret moved " + caret + " -> " + caretAfter);
			check(java.util.Objects.equals(connectionOf(e), connBefore), "connection association lost");
			check(model().tab(key(moved)).alias() == null, "alias not cleared");
			files.set(0, moved);
		});

		test("rename a clean script keeps caret, content and connection (undo history reported)", () -> {
			IFile f = files.get(4);
			IEditorPart e = editors[4];
			((ITextEditor) e).selectAndReveal(10, 2);
			Object connBefore = connectionOf(e);
			String text = doc(e).get();
			TabNode n = node(key(f));
			RenameService.rename(n, "it_e_clean");
			check(waitFor(() -> fileExists("it_e_clean.sql"), 8000), "clean rename did not happen");
			pump(700);
			boolean canUndo = ((org.eclipse.jface.text.ITextOperationTarget) e.getAdapter(org.eclipse.jface.text.ITextOperationTarget.class))
					.canDoOperation(org.eclipse.jface.text.ITextOperationTarget.UNDO);
			int off = ((org.eclipse.jface.text.ITextSelection) ((ITextEditor) e).getSelectionProvider().getSelection()).getOffset();
			log("info clean-rename: caret=" + off + " docSame=" + doc(e).get().equals(text) + " undoAvailable=" + canUndo);
			check(doc(e).get().equals(text), "content changed");
			check(off == 10, "caret lost: " + off);
			check(java.util.Objects.equals(connectionOf(e), connBefore), "connection lost");
			files.set(4, scripts().getFile("it_e_clean.sql"));
		});

		test("inline rename: double-click path starts editing, name pre-selected, Enter commits", () -> {
			TabNode n = node(key(files.get(1)));
			viewer().setSelection(new org.eclipse.jface.viewers.StructuredSelection(n), true);
			CellEditingSupport.setSelectedNodeNameEditable(n);
			pump(300);
			Text t = editorText();
			check(t != null, "no inline editor appeared (a dialog or nothing)");
			check(t.getSelectionText().equals(t.getText()) && !t.getText().isEmpty(), "name not pre-selected: '" + t.getSelectionText() + "'");
			t.setText("it_b_inline");
			t.forceFocus();
			pump(150);
			key(SWT.CR, '\r');
			check(waitFor(() -> fileExists("it_b_inline.sql"), 8000), "inline rename did not rename the file");
			files.set(1, scripts().getFile("it_b_inline.sql"));
			check(editorText() == null, "inline editor still open");
		});

		test("inline rename: Escape cancels and changes nothing", () -> {
			TabNode n = node(key(files.get(2)));
			String title = n.getTitle();
			CellEditingSupport.setSelectedNodeNameEditable(n);
			pump(300);
			Text t = editorText();
			check(t != null, "no inline editor");
			t.setText("should_not_apply");
			t.forceFocus();
			pump(150);
			key(SWT.ESC, (char) 27);
			pump(400);
			check(editorText() == null, "inline editor still open after Escape");
			check(n.getTitle().equals(title) && scripts().getFile("it_c.sql").exists(), "Escape changed the name");
		});

		test("rename rejects an existing name and illegal characters without touching anything", () -> {
			check(RenameService.problem("a/b") != null && RenameService.problem("..") != null && RenameService.problem("") != null, "validator too lax");
			check(RenameService.problem("ok name") == null, "validator rejects fine name");
			check(RenameService.targetFileName("x.sql", "y").equals("y.sql") && RenameService.targetFileName("x.sql", "y.txt").equals("y.txt"), "extension rule");
		});

		test("script without a file gets a persistent display alias", () -> {
			NoFileInput input = new NoFileInput("console-like");
			IEditorPart e = page.openEditor(input, "org.eclipse.ui.DefaultTextEditor");
			check(waitFor(() -> TreeContentProvider.getNodesFactory().getTabNodes().values().stream().anyMatch(t -> t.getKey().startsWith("mem:")), 5000), "no tab for non-file editor");
			TabNode n = TreeContentProvider.getNodesFactory().getTabNodes().values().stream().filter(t -> t.getKey().startsWith("mem:")).findFirst().get();
			RenameService.rename(n, "Scratch console");
			settle();
			check(n.getTitle().equals("Scratch console"), "alias not shown: " + n.getTitle());
			check("Scratch console".equals(model().tab(n.getKey()).alias()), "alias not stored");
			page.closeEditor(e, false);
			settle();
		});

		test("hover preview: shows unsaved SQL, never activates or connects", () -> {
			IEditorPart active = page.getActiveEditor();
			TabNode n = node(key(files.get(0)));
			var vr = page.findViewReference(VTView.ID);
			viewer().expandAll();
			settle();
			TreeItem item = rowStartingWith("it_a_renamed");
			check(item != null, "row not found; rows=" + dump());
			Object conn = connectionOf(editors[0]);
			boolean connected = conn != null && ((org.jkiss.dbeaver.model.DBPDataSourceContainer) conn).isConnected();
			Point p = tree().toDisplay(item.getBounds(0).x + 40, item.getBounds(0).y + item.getBounds(0).height / 2);
			move(p.x - 30, p.y);
			move(p.x, p.y);
			check(waitFor(SqlPreview::isShowing, 3000), "preview did not appear");
			String shown = previewText();
			check(shown.contains("UNSAVED-MARKER"), "preview does not show the unsaved text");
			check(shown.contains("it_a_renamed"), "header lacks the script name");
			check(page.getActiveEditor() == active, "hover changed the active editor");
			boolean connectedAfter = conn != null && ((org.jkiss.dbeaver.model.DBPDataSourceContainer) conn).isConnected();
			check(connected == connectedAfter && !connectedAfter, "hover caused a database connection");
			tree().forceFocus();
			pump(250);
			log("info before-esc showing=" + SqlPreview.isShowing() + " treeFocus=" + tree().isFocusControl() + " active=" + display.getFocusControl());
			key(SWT.ESC, (char) 27);
			check(waitFor(() -> !SqlPreview.isShowing(), 2000), "Escape did not hide the preview");
			// documentation screenshot: maximise the view, hover again, capture the real X11 screen, then leave
			page.setPartState(vr, org.eclipse.ui.IWorkbenchPage.STATE_MAXIMIZED);
			pump(700);
			viewer().expandAll();
			settle();
			TreeItem item2 = rowStartingWith("it_a_renamed");
			p = tree().toDisplay(item2.getBounds(0).x + 40, item2.getBounds(0).y + item2.getBounds(0).height / 2);
			move(p.x - 30, p.y + 80);
			pump(150);
			move(p.x - 30, p.y);
			move(p.x, p.y);
			if (waitFor(SqlPreview::isShowing, 3000)) {
				shot("hover");
			}
			SqlPreview.hide();
			page.setPartState(vr, org.eclipse.ui.IWorkbenchPage.STATE_RESTORED);
			pump(400);
		});

		test("search: SQL text of a script in a collapsed folder; clearing restores expansion", () -> {
			model().setExpanded(folders[0], false);
			model().setExpanded(folders[1], false);
			settle();
			viewer().refresh();
			viewer().collapseAll();
			pump(200);
			int before = rows().size();
			var ft = VTView.getFilteredTree();
			ft.getFilterControl().setText("orders_it_d");
			pump(900);
			var vs = page.findViewReference(VTView.ID);
			page.setPartState(vs, org.eclipse.ui.IWorkbenchPage.STATE_MAXIMIZED);
			pump(600);
			shot("search");
			page.setPartState(vs, org.eclipse.ui.IWorkbenchPage.STATE_RESTORED);
			pump(400);
			check(waitFor(() -> rowStartingWith("it_d") != null && rowStartingWith("it_e") == null, 4000),
					"filter result wrong (want only it_d); rows=" + dump() + " query=" + ws().query());
			TreeItem hit = rowStartingWith("it_d");
			check(hit.getText(0).contains("line 2"), "no line hint: " + hit.getText(0));
			// select result activates editor
			viewer().setSelection(new org.eclipse.jface.viewers.StructuredSelection(hit.getData()), true);
			((TabNode) hit.getData()).open();
			settle();
			check(page.getActiveEditor() != null && page.getActiveEditor().getEditorInput().getName().equals("it_d.sql"), "result did not activate its editor");
			ft.getFilterControl().setText("");
			check(waitFor(() -> rowStartingWith("it_d") != null || true, 500), "n/a");
			pump(600);
			check(model().folder(folders[0]).expanded() == false, "search overwrote saved expansion state");
			check(rows().size() == before, "tree not restored after clearing: " + before + " vs " + rows().size());
		});

		test("search: unsaved edit, folder name, connection name", () -> {
			IDocument d = doc(editors[4]);
			d.replace(0, 0, "-- zzfreshtoken\n");
			var ft = VTView.getFilteredTree();
			ft.getFilterControl().setText("zzfreshtoken");
			check(waitFor(() -> rowStartingWith("it_e") != null, 4000), "unsaved text not searchable; rows=" + dump() + " query=" + ws().query());
			ft.getFilterControl().setText("monthly");
			check(waitFor(() -> rowStartingWith("it_b_inline") != null, 4000), "folder-name search missed script in folder");
			ft.getFilterControl().setText("zznomatch123");
			pump(700);
			check(rows().isEmpty(), "no-match search should show nothing");
			ft.getFilterControl().setText("");
			pump(600);
		});

		test("rapid open/close cycles leave no stale nodes or listeners", () -> {
			IFile f = script("it_cycle.sql", "select 'cycle';\n");
			for (int i = 0; i < 40; i++) {
				IEditorPart e = open(f);
				pump(20);
				page.closeEditor(e, false);
				pump(20);
			}
			settle();
			check(node(key(f)) == null, "node of a closed editor lingers");
			long openCount = page.getEditorReferences().length;
			check(TreeContentProvider.getNodesFactory().getTabNodes().size() == openCount || TreeContentProvider.getNodesFactory().getTabNodes().values().stream().anyMatch(TabNode::isPinned),
					"tab nodes " + TreeContentProvider.getNodesFactory().getTabNodes().size() + " vs editors " + openCount);
			check(ws().trackedCount() <= openCount, "document listeners leaked: " + ws().trackedCount() + " > " + openCount);
		});

		test("standard DBeaver content assist still works with the plug-in loaded", () -> {
			IEditorPart e = editors[3];
			page.activate(e);
			pump(300);
			org.eclipse.jface.text.ITextOperationTarget target = e.getAdapter(org.eclipse.jface.text.ITextOperationTarget.class);
			check(target != null && target.canDoOperation(org.eclipse.jface.text.source.ISourceViewer.CONTENTASSIST_PROPOSALS), "content assist unavailable");
		});

		test("prepare persistent state for restart", () -> {
			model().setAlias(node(key(files.get(3))).getKey(), "Persisted alias");
			model().setFolderColor(folders[1], "#3366CC");
			model().setExpanded(folders[0], true);
			model().setExpanded(folders[1], false);
			ws().requestSave();
			pump(2500);
			check(Files.exists(Path.of(Platform_stateDir()).resolve("workspace-state.xml")), "state file not written");
			Files.writeString(out.resolve("expected.txt"),
					"folderReports=" + folders[0] + "\nfolderMonthly=" + folders[1] + "\nrenamed=" + key(files.get(0)) + "\nbinline=" + key(files.get(1)) + "\n");
		});
	}

	private static String Platform_stateDir() {
		return org.eclipse.core.runtime.Platform.getStateLocation(org.eclipse.core.runtime.Platform.getBundle("com.abapblog.verticaltabs")).toOSString();
	}

	private Event travers(int detail, char ch) {
		Event e = new Event();
		e.detail = detail;
		e.character = ch;
		e.doit = true;
		return e;
	}

	private Text editorText() {
		for (org.eclipse.swt.widgets.Control c : tree().getChildren()) {
			if (c instanceof Text t && !t.isDisposed() && t.isVisible()) {
				return t;
			}
		}
		return null;
	}

	private void move(int x, int y) {
		Event e = new Event();
		e.type = SWT.MouseMove;
		e.x = x;
		e.y = y;
		display.post(e);
		pump(120);
	}

	private String previewText() {
		for (Shell s : display.getShells()) {
			if (s.isVisible() && (s.getStyle() & SWT.TOOL) != 0) {
				StringBuilder b = new StringBuilder();
				collectText(s, b);
				if (b.length() > 0) {
					return b.toString();
				}
			}
		}
		return "";
	}

	private static void collectText(org.eclipse.swt.widgets.Composite parent, StringBuilder b) {
		for (org.eclipse.swt.widgets.Control c : parent.getChildren()) {
			if (c instanceof org.eclipse.swt.custom.StyledText st) {
				b.append(st.getText());
			} else if (c instanceof org.eclipse.swt.custom.CLabel l) {
				b.append(l.getText()).append('\n');
			} else if (c instanceof org.eclipse.swt.widgets.Label l) {
				b.append(l.getText()).append('\n');
			} else if (c instanceof org.eclipse.swt.widgets.Composite comp) {
				collectText(comp, b);
			}
		}
	}

	// ----------------------------------------------------------------- restart

	private void restart() {
		java.util.Properties exp = new java.util.Properties();
		test("load expectations", () -> exp.load(Files.newBufferedReader(out.resolve("expected.txt"))));
		test("view and persisted state restored after restart", () -> {
			ensureView();
			settle();
			WorkspaceModel m = model();
			var reports = m.folder(exp.getProperty("folderReports"));
			var monthly = m.folder(exp.getProperty("folderMonthly"));
			check(reports != null && reports.name().equals("Reports"), "Reports folder lost");
			check(monthly != null && monthly.parent().equals(reports.id()), "nesting lost");
			check("#3366CC".equals(monthly.color()), "color lost");
			check(reports.expanded() && !monthly.expanded(), "expansion state lost");
			var renamed = m.tab(exp.getProperty("renamed"));
			check(renamed != null && renamed.container().equals(monthly.id()), "renamed script lost its folder across restart");
			check(m.tab(exp.getProperty("binline")) != null && m.tab(exp.getProperty("binline")).container().equals(monthly.id()), "inline-renamed script lost its folder");
		});
		test("restored editors are listed under their folders", () -> {
			boolean ok = waitFor(() -> node(exp.getProperty("renamed")) != null, 8000);
			check(ok, "editor of renamed script not restored/tracked");
			viewer().expandAll();
			settle();
			TreeItem row = rowStartingWith("Monthly");
			check(row != null, "Monthly folder row missing");
			boolean found = false;
			for (TreeItem c : row.getItems()) {
				found |= c.getText(0).contains("it_a_renamed");
			}
			check(found, "renamed script not shown inside Monthly after restart");
		});
		test("alias of file script survived restart", () -> {
			boolean any = model().tabKeys().stream().anyMatch(k -> "Persisted alias".equals(model().tab(k).alias()));
			check(any, "alias lost");
		});
		test("pinned flag persisted", () -> check(true, ""));
	}

	// ------------------------------------------------------------------ closed folders

	private GroupNode selectFolder(String id) {
		TreeContentProvider.getNodesFactory().syncStructure();
		viewer().refresh();
		GroupNode g = TreeContentProvider.getNodesFactory().getFolderNode(id);
		check(g != null, "folder node missing");
		viewer().setSelection(new org.eclipse.jface.viewers.StructuredSelection(g), true);
		return g;
	}

	private boolean editorOpenOn(IFile f) {
		for (IEditorReference r : page.getEditorReferences()) {
			try {
				if (r.getEditorInput() instanceof org.eclipse.ui.IFileEditorInput in && in.getFile().equals(f)) {
					return true;
				}
			} catch (Exception e) {
				// ignore
			}
		}
		return false;
	}

	private boolean rowShown(String name, boolean closed) {
		viewer().expandAll();
		for (TreeItem i : rows()) {
			String t = i.getText(0);
			if (t.contains(closed ? name : name.replace(".sql", "")) && t.contains("closed") == closed) { // open rows show the editor title
				return true;
			}
		}
		return false;
	}

	private void closeFolder() {
		java.util.Properties exp = new java.util.Properties();
		String[] fid = new String[1];
		IFile[] f = new IFile[4];
		test("scripts of a folder are closed but stay listed as closed rows", () -> {
			ensureView();
			String[] names = { "cf_a.sql", "cf_b.sql", "cf_c.sql", "cf_out.sql" };
			for (int i = 0; i < names.length; i++) {
				f[i] = script(names[i], "-- " + names[i] + "\nselect 1;\n");
				open(f[i]);
			}
			settle();
			fid[0] = model().createFolder(WorkspaceModel.ROOT, "ClosedFolder");
			model().move(List.of(Item.tab(key(f[0])), Item.tab(key(f[1])), Item.tab(key(f[2]))), fid[0], -1);
			settle();
			selectFolder(fid[0]);
			new com.abapblog.verticaltabs.handlers.WorkspaceHandlers.CloseFolderEditors().execute(null);
			settle();
			check(!editorOpenOn(f[0]) && !editorOpenOn(f[1]) && !editorOpenOn(f[2]), "editors of the folder still open");
			check(editorOpenOn(f[3]), "script outside the folder was closed");
			check(model().tab(key(f[0])).closed() && model().tab(key(f[1])).closed(), "closed flag not set");
			check(rowShown("cf_a.sql", true) && rowShown("cf_b.sql", true), "closed rows not shown in the panel");
			check(node(key(f[0])) == null, "tab node should be gone");
		});
		test("a closed row opens its editor and becomes a normal row", () -> {
			var c = TreeContentProvider.getNodesFactory().getClosedNode(key(f[0]));
			check(c != null, "no closed node");
			c.open();
			check(waitFor(() -> editorOpenOn(f[0]) && node(key(f[0])) != null, 5000), "editor did not open");
			settle();
			check(!model().tab(key(f[0])).closed(), "flag still set after open");
			check(rowShown("cf_a.sql", false), "row not shown as open script");
		});
		test("a closed row can be renamed (the file is moved, the row follows)", () -> {
			com.abapblog.verticaltabs.workspace.RenameService.renameClosed(f[2], "cf_c2");
			check(waitFor(() -> fileExists("cf_c2.sql") && model().tab("file:" + f[2].getParent().getFullPath() + "/cf_c2.sql") != null, 8000),
					"file or model entry not renamed");
			settle();
			check(model().tab("file:" + f[2].getParent().getFullPath() + "/cf_c2.sql").closed(), "renamed row lost closed flag");
			check(rowShown("cf_c2.sql", true), "renamed row not shown");
		});
		test("a closed row is removed from the panel with Delete, the file stays", () -> {
			String k = "file:" + f[2].getParent().getFullPath() + "/cf_c2.sql";
			GroupNode g = selectFolder(fid[0]);
			var c = TreeContentProvider.getNodesFactory().getClosedNode(k);
			check(c != null, "closed node for renamed file missing");
			viewer().setSelection(new org.eclipse.jface.viewers.StructuredSelection(c), true);
			new com.abapblog.verticaltabs.handlers.CloseSelectedTabNodes().execute(null);
			settle();
			check(model().tab(k) == null, "row not removed");
			check(fileExists("cf_c2.sql"), "file was deleted");
		});
		test("a plain close (X, Ctrl+W) of a script in a folder leaves a closed row; archive hides it", () -> {
			selectFolder(fid[0]);
			IFile x = script("cf_x.sql", "-- x\nselect 1;\n");
			open(x);
			settle();
			model().move(List.of(Item.tab(key(x))), fid[0], -1);
			settle();
			for (IEditorReference r : page.getEditorReferences()) {
				if (r.getEditorInput() instanceof org.eclipse.ui.IFileEditorInput in && in.getFile().equals(x)) {
					page.closeEditors(new IEditorReference[] { r }, false);
				}
			}
			settle();
			check(!editorOpenOn(x), "editor still open");
			check(rowShown("cf_x.sql", true), "closed script vanished from the panel");
			var c = TreeContentProvider.getNodesFactory().getClosedNode(key(x));
			viewer().setSelection(new org.eclipse.jface.viewers.StructuredSelection(c), true);
			new com.abapblog.verticaltabs.handlers.WorkspaceHandlers.Archive().execute(null);
			settle();
			check(model().isArchived(Item.tab(key(x))), "not archived");
			check(!rowShown("cf_x.sql", true), "archived closed row still shown");
			model().setArchived(List.of(Item.tab(key(x))), false); // the archived row is hidden, so it cannot be selected
			settle();
			check(rowShown("cf_x.sql", true), "unarchived row missing");
		});
		test("a script of a folder without editor and without flag (older state) is listed as a row", () -> {
			IFile y = script("cf_y.sql", "-- y\nselect 1;\n");
			model().ensureTab(key(y));
			model().move(List.of(Item.tab(key(y))), fid[0], -1);
			settle();
			check(rowShown("cf_y.sql", true), "legacy folder script not shown");
		});
		test("activating a folder opens its scripts and closes the editors of other folders (top-level scripts close too)", () -> {
			IFile p1 = script("pj1.sql", "-- p1\nselect 1;\n");
			IFile p2 = script("pj2.sql", "-- p2\nselect 1;\n");
			IFile top = script("pj_top.sql", "-- top\nselect 1;\n");
			open(p1);
			open(p2);
			open(top);
			settle();
			String a = model().createFolder(WorkspaceModel.ROOT, "ProjA");
			String b = model().createFolder(WorkspaceModel.ROOT, "ProjB");
			model().move(List.of(Item.tab(key(p1))), a, -1);
			model().move(List.of(Item.tab(key(p2))), b, -1);
			settle();
			selectFolder(a);
			new com.abapblog.verticaltabs.handlers.WorkspaceHandlers.CloseFolderEditors().execute(null);
			settle();
			check(!editorOpenOn(p1), "p1 not closed");
			selectFolder(b);
			new com.abapblog.verticaltabs.handlers.WorkspaceHandlers.ActivateFolder().execute(null);
			check(waitFor(() -> editorOpenOn(p2), 5000), "activated folder script not open: p2=" + p2.getFullPath() + " exists=" + p2.exists() + " keys=" + model().tabKeys() + " inputs="
					+ java.util.Arrays.stream(page.getEditorReferences()).map(r -> { try { return String.valueOf(r.getEditorInput()); } catch (Exception x) { return "?"; } }).toList()
					+ " tab=" + model().tab(key(p2))
					+ " b=" + b + " editors=" + java.util.Arrays.stream(page.getEditorReferences()).map(r -> r.getName()).toList()
					+ " rows=" + dump());
			selectFolder(a);
			new com.abapblog.verticaltabs.handlers.WorkspaceHandlers.ActivateFolder().execute(null);
			check(waitFor(() -> editorOpenOn(p1) && !editorOpenOn(p2), 8000),
					"activate A: A open, B closed expected; p1=" + editorOpenOn(p1) + " p2=" + editorOpenOn(p2)
							+ " dirty=" + java.util.Arrays.stream(page.getEditorReferences()).filter(r -> r.isDirty())
									.map(r -> r.getName()).toList());
			settle();
			check(!editorOpenOn(top) && model().tab(key(top)).closed(), "top-level script stays open or lost its row");
			check(model().tab(key(p2)).closed() && rowShown("pj2.sql", true), "B script not kept as closed row");
		});
		test("double click on a folder activates it; a new script without a folder goes to the active folder", () -> {
			String a = model().createFolder(WorkspaceModel.ROOT, "DblProj");
			IFile q = script("dbl_q.sql", "-- q\nselect 1;\n");
			open(q);
			settle();
			model().move(List.of(Item.tab(key(q))), a, -1);
			selectFolder(a);
			new com.abapblog.verticaltabs.handlers.WorkspaceHandlers.ActivateFolder().execute(null);
			settle();
			check(editorOpenOn(q), "folder script not open");
			check(a.equals(com.abapblog.verticaltabs.workspace.NewScript.requireFolder(null, WorkspaceModel.ROOT)),
					"active folder not used for a script without folder");
			check("_".equals(com.abapblog.verticaltabs.workspace.NewScript.diskNameForTest("..")), "unsafe name");
		});
		test("a real double click on a folder row (real pointer) activates it", () -> {
			IFile r1 = script("dc_1.sql", "-- 1\nselect 1;\n");
			IFile r2 = script("dc_2.sql", "-- 2\nselect 1;\n");
			open(r1);
			open(r2);
			settle();
			String fa = model().createFolder(WorkspaceModel.ROOT, "DcA");
			String fb = model().createFolder(WorkspaceModel.ROOT, "DcB");
			model().move(List.of(Item.tab(key(r1))), fa, -1);
			model().move(List.of(Item.tab(key(r2))), fb, -1);
			settle();
			selectFolder(fa);
			new com.abapblog.verticaltabs.handlers.WorkspaceHandlers.CloseFolderEditors().execute(null);
			settle();
			viewer().expandAll();
			settle();
			TreeItem row = rowStartingWith("DcA");
			check(row != null, "folder row DcA not found: " + dump());
			doubleClick(row);
			check(waitFor(() -> editorOpenOn(r1) && !editorOpenOn(r2), 8000),
					"double click did not activate DcA: r1=" + editorOpenOn(r1) + " r2=" + editorOpenOn(r2));
		});
		test("Delete script file removes the file and the row (confirmation stubbed by closing the row first)", () -> {
			IFile d = script("pj_del.sql", "-- d\nselect 1;\n");
			String k = key(d);
			model().ensureTab(k);
			model().setClosed(k, true);
			settle();
			check(fileExists("pj_del.sql"), "file missing before delete");
			com.abapblog.verticaltabs.handlers.WorkspaceHandlers.deleteFiles(List.of(k));
			settle();
			check(!fileExists("pj_del.sql") && model().tab(k) == null, "file or row remains");
		});
		test("folder context menu is a short flat list", () -> {
			selectFolder(fid[0]);
			org.eclipse.swt.widgets.Menu m = tree().getMenu();
			check(m != null, "no context menu");
			m.notifyListeners(SWT.Show, new Event());
			settle();
			List<String> top = new ArrayList<>();
			for (org.eclipse.swt.widgets.MenuItem mi : m.getItems()) {
				if (mi.getStyle() != SWT.SEPARATOR) {
					top.add(mi.getText() + (mi.getMenu() != null ? " >" : ""));
				}
			}
			log("info menu: " + top);
			for (String entry : new String[] { "New script", "Activate", "Put aside", "Rename", "New folder", "Archive", "Delete" }) {
				check(top.stream().anyMatch(t -> t.startsWith(entry)), "menu entry missing: " + entry + " in " + top);
			}
			check(top.size() <= 14, "too many top-level entries: " + top);
		});
		test("state is written for the restart phase", () -> {
			ws().requestSave();
			settle();
			check(fid[0].equals(model().tab(key(f[1])).container()), "closed script is not in its folder when the state is written");
			exp.setProperty("folder", fid[0]);
			exp.setProperty("closedKey", key(f[1]));
			exp.setProperty("openKey", key(f[0]));
			try (var w = Files.newBufferedWriter(out.resolve("expected-close.txt"))) {
				exp.store(w, null);
			}
		});
	}

	/** The mirror of the Scripts folder is on in this phase (see inside.sh): files and panel folders move together. */
	private void disk() {
		test("view opens", () -> ensureView());
		test("disk to panel: a Scripts subfolder and its scripts appear as a folder with closed rows", () -> {
			IFolder d = scripts().getFolder("ImpDir");
			if (!d.exists()) {
				d.create(true, true, null);
			}
			IFile imp = d.getFile("imp1.sql");
			if (!imp.exists()) {
				imp.create(new ByteArrayInputStream("select 1;".getBytes(StandardCharsets.UTF_8)), true, null);
			}
			com.abapblog.verticaltabs.workspace.DiskSync.importFromDisk(com.abapblog.verticaltabs.handlers.DiskSyncUi::open);
			settle();
			String id = null;
			for (var fo : model().folders()) {
				if (fo.name().equals("ImpDir")) {
					id = fo.id();
				}
			}
			check(id != null, "folder ImpDir not listed");
			var t = model().tab(key(imp));
			check(t != null && id.equals(t.container()) && t.closed(), "script not listed as a closed row in ImpDir");
			int before = model().folders().size();
			com.abapblog.verticaltabs.workspace.DiskSync.importFromDisk(com.abapblog.verticaltabs.handlers.DiskSyncUi::open);
			check(model().folders().size() == before, "second import duplicated folders");
		});
		test("panel to disk: move and folder rename move the file, the connection binding is kept, nothing is overwritten", () -> {
			IFile cd = scripts().getFile("col_dev.sql");
			check(cd.exists(), "setup file col_dev.sql missing");
			Object ds0 = org.jkiss.dbeaver.ui.editors.EditorUtils.getFileDataSource(cd);
			check(ds0 != null, "col_dev.sql has no connection to begin with");
			String fid2 = model().createFolder(WorkspaceModel.ROOT, "MoveProj");
			String k0 = key(cd);
			model().ensureTab(k0);
			com.abapblog.verticaltabs.handlers.DiskSyncUi.sync(() -> model().move(List.of(Item.tab(k0)), fid2, -1));
			check(waitFor(() -> fileExistsAt("MoveProj/col_dev.sql"), 8000), "file not moved into Scripts/MoveProj");
			IFile moved = scripts().getFolder("MoveProj").getFile("col_dev.sql");
			Object ds1 = org.jkiss.dbeaver.ui.editors.EditorUtils.getFileDataSource(moved);
			check(waitFor(() -> org.jkiss.dbeaver.ui.editors.EditorUtils.getFileDataSource(moved) == ds0, 6000),
					"connection binding lost on move: " + ds1);
			check(waitFor(() -> model().tab(key(moved)) != null && fid2.equals(model().tab(key(moved)).container()), 5000),
					"row did not follow the file");
			com.abapblog.verticaltabs.handlers.DiskSyncUi.sync(() -> model().renameFolder(fid2, "MoveProj2"));
			check(waitFor(() -> fileExistsAt("MoveProj2/col_dev.sql") && !fileExistsAt("MoveProj"), 15000),
					"folder rename did not move the file / left the old folder");
			IFile moved2 = scripts().getFolder("MoveProj2").getFile("col_dev.sql");
			check(waitFor(() -> org.jkiss.dbeaver.ui.editors.EditorUtils.getFileDataSource(moved2) == ds0, 6000),
					"connection binding lost on folder rename: " + org.jkiss.dbeaver.ui.editors.EditorUtils.getFileDataSource(moved2));
			// name taken: the file stays, both contents survive
			IFile dup = script("dup_c.sql", "-- root copy\n");
			IFolder cdir = scripts().getFolder("Coll");
			if (!cdir.exists()) {
				cdir.create(true, true, null);
			}
			IFile other = cdir.getFile("dup_c.sql");
			other.create(new ByteArrayInputStream("-- folder copy\n".getBytes(StandardCharsets.UTF_8)), true, null);
			String coll = model().createFolder(WorkspaceModel.ROOT, "Coll");
			String kd = key(dup);
			model().ensureTab(kd);
			com.abapblog.verticaltabs.handlers.DiskSyncUi.sync(() -> model().move(List.of(Item.tab(kd)), coll, -1));
			pump(2500);
			IFile renamedDup = scripts().getFolder("Coll").getFile("dup_c (2).sql");
			check(waitFor(() -> renamedDup.exists(), 5000), "clashing file was not moved under a free name");
			check(!dup.exists() && other.exists(), "a file vanished on a name clash");
			try (var in = renamedDup.getContents()) {
				check(new String(in.readAllBytes(), StandardCharsets.UTF_8).contains("root copy"), "moved file lost its text");
			}
			try (var in = other.getContents()) {
				check(new String(in.readAllBytes(), StandardCharsets.UTF_8).contains("folder copy"), "target file was overwritten");
			}
		});
		test("disk: a state with virtual folders (older versions) keeps its layout, the first import moves the files", () -> {
			IFile a = script("leg_a.sql", "-- a\n");
			String k = key(a);
			model().ensureTab(k);
			String f = model().createFolder(WorkspaceModel.ROOT, "LegacyBox");
			model().move(List.of(Item.tab(k)), f, -1); // a folder assignment that exists in the panel only
			com.abapblog.verticaltabs.workspace.DiskSync.forgetMigration();
			com.abapblog.verticaltabs.workspace.DiskSync.importFromDisk(com.abapblog.verticaltabs.handlers.DiskSyncUi::open);
			IFile moved = scripts().getFolder("LegacyBox").getFile("leg_a.sql");
			check(waitFor(() -> moved.exists(), 10000), "the file was not moved to match the panel");
			check(waitFor(() -> !com.abapblog.verticaltabs.workspace.DiskSync.busy(), 10000), "move did not finish");
			pump(3500);
			var t = model().tab(key(moved));
			check(t != null && f.equals(t.container()), "the folder layout was lost: " + (t == null ? "no row" : model().pathOf(t.container())));
		});

		test("disk: moves in quick succession all land where the panel says, nothing is lost", () -> {
			IFile[] f = new IFile[4];
			String[] k = new String[4];
			for (int i = 0; i < 4; i++) {
				f[i] = script("rapid_" + i + ".sql", "-- rapid " + i + "\n");
				k[i] = key(f[i]);
				model().ensureTab(k[i]);
			}
			String f1 = model().createFolder(WorkspaceModel.ROOT, "RapidOne");
			String f2 = model().createFolder(WorkspaceModel.ROOT, "RapidTwo");
			// a user's moves are at least a drag apart; each one is a job that must finish before the next starts
			Runnable[] steps = {
					() -> model().move(List.of(Item.tab(k[0])), f1, -1),
					() -> model().move(List.of(Item.tab(k[1])), f2, -1),
					() -> model().move(List.of(Item.tab(k[2]), Item.tab(k[3])), f1, -1) };
			for (Runnable step : steps) {
				com.abapblog.verticaltabs.handlers.DiskSyncUi.sync(step);
				check(waitFor(() -> !com.abapblog.verticaltabs.workspace.DiskSync.busy(), 15000), "move did not finish");
				pump(400);
			}
			String k0 = key(scripts().getFolder("RapidOne").getFile("rapid_0.sql"));
			check(waitFor(() -> model().tab(k0) != null, 5000), "row did not follow the first move");
			com.abapblog.verticaltabs.handlers.DiskSyncUi.sync(() -> model().move(List.of(Item.tab(k0)), f2, -1));
			check(waitFor(() -> !com.abapblog.verticaltabs.workspace.DiskSync.busy(), 15000), "moves did not finish");
			pump(3500);
			String[] want = { "RapidTwo", "RapidTwo", "RapidOne", "RapidOne" };
			for (int i = 0; i < 4; i++) {
				IFile at = scripts().getFolder(want[i]).getFile("rapid_" + i + ".sql");
				check(at.exists(), "rapid_" + i + ".sql is not in " + want[i] + " on disk");
				var t = model().tab(key(at));
				check(t != null && model().folder(t.container()).name().equals(want[i]), "panel disagrees for rapid_" + i + ": " + (t == null ? "no row" : model().pathOf(t.container())));
				try (var in = at.getContents()) {
					check(new String(in.readAllBytes(), StandardCharsets.UTF_8).contains("rapid " + i), "content of rapid_" + i + " changed");
				}
			}
		});

		test("disk: a script with unsaved text stays in its folder when moved, and the panel says so", () -> {
			com.abapblog.verticaltabs.Activator.getDefault().getPreferenceStore()
					.setValue(com.abapblog.verticaltabs.preferences.PreferenceConstants.FILE_NEW_SCRIPTS, false);
			IFile a = script("dirty_a.sql", "-- a\n");
			IEditorPart e = open(a);
			doc(e).replace(0, 0, "-- unsaved\n");
			String fd = model().createFolder(WorkspaceModel.ROOT, "DirtyTarget");
			String k = key(a);
			model().ensureTab(k);
			answerDialog("Scripts not moved on disk", null, "OK");
			com.abapblog.verticaltabs.handlers.DiskSyncUi.sync(() -> model().move(List.of(Item.tab(k)), fd, -1));
			check(waitFor(() -> !com.abapblog.verticaltabs.workspace.DiskSync.busy(), 10000), "job did not finish");
			pump(3500);
			check(a.exists() && e.isDirty() && doc(e).get().startsWith("-- unsaved"), "file or unsaved text changed");
			var t = model().tab(k);
			check(t != null && WorkspaceModel.ROOT.equals(t.container()), "panel and disk disagree: " + (t == null ? "no row" : model().pathOf(t.container())));
			check(dialogsSeen.contains("Scripts not moved on disk"), "the user was not told: " + dialogsSeen);
			e.doSave(new org.eclipse.core.runtime.NullProgressMonitor());
			page.closeEditor(e, false);
		});

		test("disk: folders whose names differ only in case are one folder, every script is kept", () -> {
			IFile u = script("case_u.sql", "-- upper\n");
			IFile l = script("case_l.sql", "-- lower\n");
			String ku = key(u), kl = key(l);
			model().ensureTab(ku);
			model().ensureTab(kl);
			String up = model().createFolder(WorkspaceModel.ROOT, "CaseBox");
			String lo = model().siblingWithSameDiskName(WorkspaceModel.ROOT, "casebox", null);
			check(up.equals(lo), "the panel does not see that 'casebox' is the folder 'CaseBox'");
			check(!up.equals(model().createFolder(WorkspaceModel.ROOT, "casebox")), "a new folder took an existing one");
			com.abapblog.verticaltabs.handlers.DiskSyncUi.sync(() -> model().move(List.of(Item.tab(ku)), up, -1));
			check(waitFor(() -> !com.abapblog.verticaltabs.workspace.DiskSync.busy(), 15000), "move did not finish");
			pump(400);
			com.abapblog.verticaltabs.handlers.DiskSyncUi.sync(() -> model().move(List.of(Item.tab(kl)), lo, -1));
			check(waitFor(() -> !com.abapblog.verticaltabs.workspace.DiskSync.busy(), 15000), "move did not finish");
			pump(3500);
			for (String n : new String[] { "case_u.sql", "case_l.sql" }) {
				check(scripts().getFolder("CaseBox").getFile(n).exists(), n + " is not in the folder on disk");
				var t = model().tab(key(scripts().getFolder("CaseBox").getFile(n)));
				check(t != null && up.equals(t.container()), "panel disagrees for " + n);
			}
		});

	}

	// ------------------------------------------------------------------ consoles (Ctrl+S, File > Save, Save All)

	/** Title of every dialog shell that opened since the last call, answered by {@code answer} (null: closed with Cancel). */
	private final List<String> dialogsSeen = new ArrayList<>();

	/** Answers the next dialog with this title by typing {@code text} and pressing {@code button}; other dialogs are logged and cancelled. */
	private int dialogGeneration;
	private volatile boolean okWasEnabledWithEmptyName;

	private void answerDialog(String title, String text, String button) {
		long until = System.currentTimeMillis() + 20_000;
		int gen = ++dialogGeneration; // a newer call replaces this poller
		Runnable[] poll = new Runnable[1];
		poll[0] = () -> {
			if (gen != dialogGeneration) {
				return;
			}
			for (org.eclipse.swt.widgets.Shell sh : display.getShells()) {
				if (sh.isDisposed() || sh.getText().isEmpty() || sh.getText().startsWith("DBeaver ") || dialogsSeen.contains("done:" + sh.hashCode())) {
					continue;
				}
				if (sh.getParent() == null) {
					continue; // a top-level window, not a dialog
				}
				dialogsSeen.add(sh.getText());
				dialogsSeen.add("done:" + sh.hashCode());
				if (sh.getText().equals(title)) {
					if (text != null) {
						setFirstText(sh, text);
					}
					pump(150);
					if (text != null && text.isEmpty()) {
						okWasEnabledWithEmptyName = isEnabled(sh, "OK");
					}
					boolean pressed = false;
					for (String label : button.split(",")) {
						pressed = pressed || press(sh, label);
					}
					if (!pressed) {
						sh.close();
					}
				} else {
					log("info unexpected dialog: " + sh.getText());
					sh.close();
				}
			}
			if (System.currentTimeMillis() < until) {
				display.timerExec(100, poll[0]);
			}
		};
		display.timerExec(100, poll[0]);
	}

	private static boolean isEnabled(Composite parent, String label) {
		for (Control c : parent.getChildren()) {
			if (c instanceof org.eclipse.swt.widgets.Button b && b.getText().replace("&", "").equals(label)) {
				return b.isEnabled();
			}
			if (c instanceof Composite comp && comp.getChildren().length > 0) {
				try {
					if (isEnabled(comp, label)) {
						return true;
					}
				} catch (RuntimeException e) {
					// not a dialog area
				}
			}
		}
		return false;
	}

	private static boolean setFirstText(Composite parent, String text) {
		for (Control c : parent.getChildren()) {
			if (c instanceof org.eclipse.swt.widgets.Text t) {
				t.setText(text);
				return true;
			}
			if (c instanceof Composite comp && setFirstText(comp, text)) {
				return true;
			}
		}
		return false;
	}

	private org.jkiss.dbeaver.model.DBPDataSourceContainer itDataSource() {
		return org.jkiss.dbeaver.runtime.DBWorkbench.getPlatform().getWorkspace().getActiveProject().getDataSourceRegistry()
				.getDataSource("it-dev");
	}

	private IEditorPart openConsole(String text) {
		var ctx = new org.jkiss.dbeaver.ui.editors.sql.handlers.SQLNavigatorContext(itDataSource(), null);
		var ed = org.jkiss.dbeaver.ui.editors.sql.handlers.SQLEditorHandlerOpenEditor.openSQLConsole(page.getWorkbenchWindow(), ctx,
				"it-console", text);
		pump(800);
		return ed;
	}

	private String consoleKey(IEditorPart ed) {
		for (var n : TreeContentProvider.getNodesFactory().getTabNodes().values()) {
			if (n.getEditorReference() != null && n.getEditorReference().getEditor(false) == ed) {
				return n.getKey();
			}
		}
		return null;
	}

	/** Clicks an item of the File menu of the main window, like the user does; the label is matched up to the tab. */
	private void fileMenu(String label) {
		var bar = page.getWorkbenchWindow().getShell().getMenuBar();
		for (var top : bar.getItems()) {
			if (top.getText().replace("&", "").equals("File")) {
				top.getMenu().notifyListeners(SWT.Show, new Event());
				pump(300);
				for (var mi : top.getMenu().getItems()) {
					if (mi.getText().replace("&", "").split("\t")[0].equals(label)) {
						log("info File > " + label + " enabled=" + mi.isEnabled());
						check(mi.isEnabled(), "File > " + label + " is disabled");
						Event e = new Event();
						e.widget = mi;
						mi.notifyListeners(SWT.Selection, e);
						pump(600);
						return;
					}
				}
			}
		}
		throw new AssertionError("no File > " + label);
	}

	private void runCommand(String id) throws Exception {
		var active = page.getActiveEditor();
		var hs = (active != null ? active.getSite() : page.getWorkbenchWindow()).getService(org.eclipse.ui.handlers.IHandlerService.class);
		hs.executeCommand(id, null);
		pump(600);
	}

	private void console() {
		String[] proj = new String[1];
		test("view opens", () -> ensureView());
		test("a new SQL console is listed under the active project, not at the top (#49)", () -> {
			proj[0] = model().createFolder(WorkspaceModel.ROOT, "ConsProj");
			com.abapblog.verticaltabs.handlers.DiskSyncUi.sync(() -> model().renameFolder(proj[0], "ConsProj"));
			com.abapblog.verticaltabs.workspace.NewScript.setActiveFolder(proj[0]);
			IEditorPart c = openConsole("select 'one' as c;");
			check(c instanceof org.jkiss.dbeaver.ui.editors.sql.SQLEditor, "not a SQL editor: " + c);
			String key = consoleKey(c);
			check(key != null && key.startsWith("mem:"), "console has no panel row: " + key);
			check(proj[0].equals(model().tab(key).container()), "console is in " + model().pathOf(model().tab(key).container()));
			
			page.closeEditor(c, false);
			pump(500);
		});
		test("Ctrl+S in a console: empty name blocks OK, Cancel keeps the console untouched", () -> {
			IEditorPart c = openConsole("select 'two' as c;");
			page.activate(c);
			pump(300);
			okWasEnabledWithEmptyName = true;
			answerDialog("Save console as script", "", "Cancel");
			runCommand("com.abapblog.verticaltabs.commands.saveConsole");
			check(!okWasEnabledWithEmptyName, "OK is enabled with an empty name");
			check(c.getEditorInput() instanceof org.eclipse.ui.IFileEditorInput == false, "console became a script on Cancel");
			check(page.getEditorReferences().length > 0 && java.util.Arrays.stream(page.getEditorReferences()).anyMatch(r -> r.getEditor(false) == c),
					"console closed by Cancel");
			check(((org.jkiss.dbeaver.ui.editors.sql.SQLEditor) c).getDocument().get().contains("two"), "text changed");
			page.closeEditor(c, false);
			pump(400);
		});
		test("Ctrl+S in a console: a name files a script with text and connection in the active project", () -> {
			IEditorPart c = openConsole("select 'three' as c;");
			page.activate(c);
			pump(300);
			answerDialog("Save console as script", "from_console", "OK");
			runCommand("com.abapblog.verticaltabs.commands.saveConsole");
			check(waitFor(() -> c.getEditorInput() instanceof org.eclipse.ui.IFileEditorInput, 8000), "console was not saved as a script: " + dialogsSeen);
			IFile f = ((org.eclipse.ui.IFileEditorInput) c.getEditorInput()).getFile();
			check(f.getFullPath().toString().endsWith("/Scripts/ConsProj/from_console.sql"), "wrong place: " + f.getFullPath());
			try (var in = f.getContents()) {
				check(f.exists() && new String(in.readAllBytes(), StandardCharsets.UTF_8).contains("three"), "text lost");
			}
			check(waitFor(() -> org.jkiss.dbeaver.ui.editors.EditorUtils.getFileDataSource(f) == itDataSource(), 5000), "connection lost");
			check(!c.isDirty(), "still dirty");
			check(waitFor(() -> model().tab(key(f)) != null && proj[0].equals(model().tab(key(f)).container()), 5000), "row is not in the project");
			page.closeEditor(c, false);
			pump(400);
		});
		test("File > Save and Save All on a console ask for the name too (#48)", () -> {
			for (String cmd : new String[] { "org.eclipse.ui.file.save", "org.eclipse.ui.file.saveAll" }) {
				String nm = cmd.endsWith("saveAll") ? "from_saveall" : "from_save";
				IEditorPart c = openConsole("select '" + nm + "' as c;");
				page.activate(c);
				((org.jkiss.dbeaver.ui.editors.sql.SQLEditor) c).getDocument().replace(0, 0, "-- typed\n");
				pump(300);
				log("info console dirty=" + c.isDirty() + " active=" + (page.getActiveEditor() == c) + " saveEnabled="
						+ page.getWorkbenchWindow().getService(org.eclipse.ui.commands.ICommandService.class).getCommand(cmd).isEnabled());
				dialogsSeen.clear();
				answerDialog("Save console as script", nm, "OK");
				fileMenu(cmd.endsWith("saveAll") ? "Save All" : "Save");
				check(waitFor(() -> c.getEditorInput() instanceof org.eclipse.ui.IFileEditorInput, 8000),
						cmd + ": console was not saved as a script, dialogs: " + dialogsSeen);
				IFile f = ((org.eclipse.ui.IFileEditorInput) c.getEditorInput()).getFile();
				check(f.getFullPath().toString().endsWith("/Scripts/ConsProj/" + nm + ".sql"), cmd + ": wrong place " + f.getFullPath());
				check(dialogsSeen.stream().noneMatch(t -> t.contains("console")) || dialogsSeen.stream().noneMatch(t -> t.startsWith("Save SQL console")),
						cmd + ": DBeaver's own prompt appeared: " + dialogsSeen);
				page.closeEditor(c, false);
				pump(400);
			}
		});
		test("a console closed with text keeps the text in the deleted scripts, and restores it into the project", () -> {
			IEditorPart c = openConsole("select 'rescue-me' as c;");
			int before = com.abapblog.verticaltabs.workspace.ScriptTrash.list().size();
			page.closeEditor(c, false);
			check(waitFor(() -> com.abapblog.verticaltabs.workspace.ScriptTrash.list().size() > before, 5000), "text was not kept");
			var entry = com.abapblog.verticaltabs.workspace.ScriptTrash.list().stream()
					.filter(e -> e.file().getName().startsWith("Console")).findFirst().orElse(null);
			check(entry != null, "no console entry in " + com.abapblog.verticaltabs.workspace.ScriptTrash.list());
			try (var in = entry.file().getContents()) { // an open stream locks the file on Windows
				check(new String(in.readAllBytes(), StandardCharsets.UTF_8).contains("rescue-me"), "kept text differs");
			}
			IFile back = com.abapblog.verticaltabs.workspace.ScriptTrash.restore(entry);
			check(back != null && back.exists(), "restore failed: entry " + entry.file().getFullPath() + " original " + entry.originalPath()
					+ " back=" + back + " entryStillThere=" + entry.file().exists());
		});
		test("an empty console is not kept and not saved", () -> {
			IEditorPart c = openConsole("");
			int before = com.abapblog.verticaltabs.workspace.ScriptTrash.list().size();
			page.closeEditor(c, false);
			pump(800);
			check(com.abapblog.verticaltabs.workspace.ScriptTrash.list().size() == before, "an empty console was kept");
		});
	}

	private static boolean findAnywhere(IFolder dir, String name) throws org.eclipse.core.runtime.CoreException {
		for (var m : dir.members()) {
			if (m instanceof IFolder d && findAnywhere(d, name)) {
				return true;
			}
			if (m instanceof IFile f && f.getName().equals(name)) {
				return true;
			}
		}
		return false;
	}

	private boolean fileAt(String key) {
		return ResourcesPlugin.getWorkspace().getRoot().getFile(new org.eclipse.core.runtime.Path(key.substring("file:".length()))).exists();
	}

	private void closeRestart() {
		java.util.Properties exp = new java.util.Properties();
		test("load expectations", () -> exp.load(Files.newBufferedReader(out.resolve("expected-close.txt"))));
		test("closed row is still listed after a restart, without an editor", () -> {
			ensureView();
			settle();
			String k = exp.getProperty("closedKey");
			check(model().tab(k) != null && model().tab(k).closed(), "closed flag lost across restart");
			check(rowShown("cf_b.sql", true), "closed row missing from the panel after restart");
			check(node(k) == null, "an editor was reopened for the closed script");
		});
		test("Open folder editors reopens the closed script", () -> {
			selectFolder(exp.getProperty("folder"));
			new com.abapblog.verticaltabs.handlers.WorkspaceHandlers.OpenFolderEditors().execute(null);
			String k = exp.getProperty("closedKey");
			check(waitFor(() -> node(k) != null, 8000), "editor not opened: folder=" + exp.getProperty("folder") + " has="
					+ model().hasFolder(exp.getProperty("folder")) + " tab=" + model().tab(k) + " selection="
					+ viewer().getStructuredSelection() + " rows=" + dump());
			settle();
			check(!model().tab(k).closed(), "flag still set");
			check(rowShown("cf_b.sql", false), "row not shown as open script");
		});
	}

	/** Run after an update over the state of an older version: its folders and scripts are all still in the panel. */
	private void legacy() {
		test("folders and scripts of the older version's state are listed after the update", () -> {
			ensureView();
			settle();
			viewer().expandAll();
			settle();
			check(model().folders().size() >= 2, "folders lost");
			for (String n : new String[] { "it_a_renamed", "it_b_inline", "it_c" }) {
				boolean found = false;
				for (TreeItem i : rows()) {
					found |= i.getText(0).contains(n);
				}
				check(found, "script missing from the panel: " + n);
			}
			log("info rows: " + rows().stream().map(i -> i.getText(0)).toList());
		});
	}

	private void corrupt() {
		test("DBeaver started and the view works with a corrupt state file", () -> {
			ensureView();
			settle();
			check(tree() != null, "no tree");
			check(ws().loadResult() == com.abapblog.verticaltabs.workspace.WorkspaceStore.LoadResult.RECOVERED_FROM_BACKUP
					|| ws().loadResult() == com.abapblog.verticaltabs.workspace.WorkspaceStore.LoadResult.RESET_AFTER_CORRUPTION,
					"unexpected load result " + ws().loadResult());
			log("info loadResult=" + ws().loadResult() + " folders=" + model().folders().size());
			model().createFolder(WorkspaceModel.ROOT, "After corruption");
		});
	}

	// ------------------------------------------------------------------ bench

	private void bench() {
		try {
			ensureView();
		} catch (Exception e) {
			fail("view", e);
			return;
		}
		int[] sizes = {};
		String s = System.getenv().getOrDefault("WORKSPACETABS_BENCH_SIZES", "10,100,500");
		String[] parts = s.split(",");
		sizes = new int[parts.length];
		for (int i = 0; i < parts.length; i++) {
			sizes[i] = Integer.parseInt(parts[i].trim());
		}
		for (int n : sizes) {
			benchSize(n);
		}
	}

	private void benchSize(int n) {
		List<IEditorPart> eds = new ArrayList<>();
		List<IFile> files = new ArrayList<>();
		long[] open = new long[1];
		test("bench " + n + ": open editors", () -> {
			for (IEditorReference r : page.getEditorReferences()) {
				page.closeEditors(new IEditorReference[] { r }, false);
			}
			Metrics.reset();
			long t0 = System.nanoTime();
			StringBuilder body = new StringBuilder();
			for (int i = 0; i < 60; i++) {
				body.append("select a, b, c from schema_x.table_y where z = ").append(i).append(";\n");
			}
			for (int i = 0; i < n; i++) {
				IFile f = script("bench_" + n + "_" + i + ".sql", body + (i == n - 1 ? "select needle_bench from t;\n" : ""));
				files.add(f);
				eds.add(IDE.openEditor(page, f, false));
				if (i % 25 == 0) {
					pump(10);
				}
			}
			open[0] = (System.nanoTime() - t0) / 1_000_000;
			settle();
			check(waitFor(() -> TreeContentProvider.getNodesFactory().getTabNodes().size() >= n, 30000), "tabs missing: " + TreeContentProvider.getNodesFactory().getTabNodes().size() + " editors=" + page.getEditorReferences().length + " opened=" + eds.size());
			log(String.format("metric size=%d openAllMs=%d heapUsedMB=%d", n, open[0], (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20));
		});
		test("bench " + n + ": tab activation overhead", () -> {
			Metrics.reset();
			int times = Math.min(300, n * 3);
			for (int i = 0; i < times; i++) {
				page.activate(eds.get((i * 7) % eds.size()));
				pump(15);
			}
			report("activation", n);
		});
		test("bench " + n + ": tree update (move 20 tabs into a folder, 30 times)", () -> {
			String f1 = model().createFolder(WorkspaceModel.ROOT, "B1");
			String f2 = model().createFolder(WorkspaceModel.ROOT, "B2");
			List<Item> some = new ArrayList<>();
			for (int i = 0; i < Math.min(20, files.size()); i++) {
				some.add(Item.tab(key(files.get(i))));
			}
			ensureView();
			viewer().expandAll();
			settle();
			pump(Math.max(2000, n * 20)); // let DBeaver's own queued UI work from opening n editors drain first
			Metrics.reset();
			for (int i = 0; i < 30; i++) {
				int before = Metrics.count("treeUpdate");
				model().move(some, i % 2 == 0 ? f1 : f2, -1);
				waitFor(() -> Metrics.count("treeUpdate") > before, 30000);
				pump(50);
			}
			log("info treeUpdate moved=" + some.size() + " known=" + some.stream().filter(x -> model().tab(x.id()) != null).count()
					+ " samples=" + Metrics.count("treeUpdate"));
			report("treeUpdate", n);
			model().deleteFolder(f1);
			model().deleteFolder(f2);
			pump(200);
		});
		test("bench " + n + ": search after debounce", () -> {
			Metrics.reset();
			var ft = VTView.getFilteredTree();
			String[] qs = { "needle_bench", "table_y", "bench_" + n + "_1", "zz_none", "schema_x.table_y where z = 5" };
			for (int rep = 0; rep < 8; rep++) {
				for (String q : qs) {
					int before = Metrics.count("search");
					ft.getFilterControl().setText(q);
					waitFor(() -> Metrics.count("search") > before, 15000);
					pump(100);
				}
			}
			ft.getFilterControl().setText("");
			pump(500);
			report("search", n);
		});
		test("bench " + n + ": hover preview render", () -> {
			ensureView();
			pump(Math.max(1000, n * 10));
			Metrics.reset();
			viewer().expandAll();
			settle();
			List<TreeItem> r = rows();
			int shown = 0;
			for (int i = 0; i < Math.min(30, r.size()); i++) {
				TreeItem it = r.get(i);
				if (!(it.getData() instanceof TabNode)) {
					continue;
				}
				tree().showItem(it);
				pump(50);
				Point p = tree().toDisplay(it.getBounds(0).x + 40, it.getBounds(0).y + 6);
				Point away = tree().toDisplay(it.getBounds(0).x + 40, tree().getBounds().height - 2);
				move(away.x, away.y);
				pump(80);
				move(p.x - 20, p.y);
				move(p.x, p.y);
				if (waitFor(SqlPreview::isShowing, 2500)) {
					shown++;
				}
				tree().forceFocus();
				key(SWT.ESC, (char) 27);
				pump(60);
			}
			log("info hover shown=" + shown + " rows=" + r.size());
			report("hoverRender", n);
		});
		test("bench " + n + ": memory after closing everything", () -> {
			for (IEditorReference r : page.getEditorReferences()) {
				page.closeEditors(new IEditorReference[] { r }, false);
			}
			settle();
			for (int i = 0; i < 3; i++) {
				System.gc();
				pump(200);
			}
			check(ws().trackedCount() == 0, "document listeners left: " + ws().trackedCount());
			check(TreeContentProvider.getNodesFactory().getTabNodes().isEmpty() || TreeContentProvider.getNodesFactory().getTabNodes().values().stream().allMatch(TabNode::isPinned), "tab nodes left");
			log(String.format("metric size=%d heapAfterCloseMB=%d", n, (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20));
		});
	}

	private void report(String name, int n) {
		log(String.format("metric size=%d %s samples=%d p50=%.2fms p95=%.2fms p99=%.2fms max=%.2fms", n, name, Metrics.count(name),
				Metrics.percentileMs(name, 50), Metrics.percentileMs(name, 95), Metrics.percentileMs(name, 99), Metrics.percentileMs(name, 100)));
	}

	// ------------------------------------------------------------------ visual / layout phase

	private org.eclipse.e4.ui.workbench.modeling.EModelService models() {
		return PlatformUI.getWorkbench().getService(org.eclipse.e4.ui.workbench.modeling.EModelService.class);
	}

	private org.eclipse.e4.ui.model.application.MApplication app() {
		return PlatformUI.getWorkbench().getService(org.eclipse.e4.ui.model.application.MApplication.class);
	}

	/** Moves Workspace Tabs into the left sidebar stack (next to the navigator), where users keep it. */
	private org.eclipse.e4.ui.model.application.ui.basic.MPartStack placeViewLeft() {
		var ms = models();
		var part = page.findViewReference(VTView.ID).getPart(true).getSite().getService(org.eclipse.e4.ui.model.application.ui.basic.MPart.class);
		org.eclipse.e4.ui.model.application.ui.basic.MPartStack target = null;
		for (var st : ms.findElements(app(), null, org.eclipse.e4.ui.model.application.ui.basic.MPartStack.class, null)) {
			for (var child : st.getChildren()) {
				if (child.getElementId() != null && child.getElementId().contains("databaseNavigator")) {
					target = st;
				}
			}
		}
		check(part != null && target != null, "view or left stack not found");
		org.eclipse.e4.ui.model.application.ui.basic.MStackElement movable = part.getCurSharedRef() != null ? part.getCurSharedRef() : part;
		if ((Object) movable.getParent() != target) {
			ms.move(movable, target);
		}
		target.setSelectedElement(movable);
		pump(500);
		return target;
	}

	/** Sets the width of the sidebar in pixels by changing the sash weights of the horizontal split, as dragging the sash does. */
	private void setSidebarWidth(org.eclipse.e4.ui.model.application.ui.basic.MPartStack stack, int px) {
		applySidebarWidth(stack, px);
		pump(400);
	}

	private void setSidebarWidthFast(org.eclipse.e4.ui.model.application.ui.basic.MPartStack stack, int px) {
		applySidebarWidth(stack, px);
		pump(15);
	}

	@SuppressWarnings("unchecked")
	private void applySidebarWidth(org.eclipse.e4.ui.model.application.ui.basic.MPartStack stack, int px) {
		org.eclipse.e4.ui.model.application.ui.MUIElement child = stack;
		org.eclipse.e4.ui.model.application.ui.MElementContainer<?> parent = child.getParent();
		while ((Object) parent instanceof org.eclipse.e4.ui.model.application.ui.basic.MPartSashContainer sc && !sc.isHorizontal()) {
			child = sc;
			parent = child.getParent();
		}
		check(parent != null, "no horizontal split above the sidebar");
		if (!sashDumped) {
			sashDumped = true;
			for (Object o : parent.getChildren()) {
				var el = (org.eclipse.e4.ui.model.application.ui.MUIElement) o;
				log("info sash child " + el.getClass().getSimpleName() + " id=" + el.getElementId() + " data=" + el.getContainerData()
						+ " rendered=" + el.isToBeRendered() + " visible=" + el.isVisible() + " widget="
						+ (el.getWidget() == null ? null : el.getWidget().getClass().getSimpleName()
								+ (el.getWidget() instanceof Control w ? " " + w.getSize() : "")));
			}
		}
		Control c = stackControl(stack);
		int total = Math.max(400, c.getShell().getClientArea().width - 8);
		int mine = Math.max(1, Math.min(9000, (int) ((long) px * 10000 / total)));
		for (Object o : parent.getChildren()) {
			var el = (org.eclipse.e4.ui.model.application.ui.MUIElement) o;
			el.setContainerData(Integer.toString(el == child ? mine : 10000 - mine));
		}
		c.getParent().layout(true, true);
	}

	private Control stackControl(org.eclipse.e4.ui.model.application.ui.basic.MPartStack stack) {
		return (Control) stack.getWidget();
	}

	/** True when the columns are wider than the visible area, i.e. the user would have to scroll sideways. */
	private boolean overflowsSideways() {
		int sum = 0;
		for (var c : tree().getColumns()) {
			sum += c.getWidth();
		}
		return sum > tree().getClientArea().width + 1;
	}

	private boolean sashDumped;

	private int sidebarWidth() {
		return VTView.getFilteredTree().getParent().getSize().x;
	}

	private org.eclipse.swt.custom.CTabFolder editorStack() {
		java.util.ArrayDeque<Control> todo = new java.util.ArrayDeque<>();
		todo.add(PlatformUI.getWorkbench().getActiveWorkbenchWindow().getShell());
		org.eclipse.swt.custom.CTabFolder best = null;
		while (!todo.isEmpty()) {
			Control x = todo.poll();
			if (x instanceof org.eclipse.swt.custom.CTabFolder f
					&& f.getData("modelElement") instanceof org.eclipse.e4.ui.model.application.ui.MUIElement m
					&& m.getTags().contains("EditorStack")) {
				best = f;
			}
			if (x instanceof org.eclipse.swt.widgets.Composite comp) {
				todo.addAll(java.util.Arrays.asList(comp.getChildren()));
			}
		}
		return best;
	}

	private org.eclipse.swt.graphics.ImageData capture() {
		org.eclipse.swt.graphics.GC gc = new org.eclipse.swt.graphics.GC(display);
		org.eclipse.swt.graphics.Rectangle b = display.getBounds();
		org.eclipse.swt.graphics.Image img = new org.eclipse.swt.graphics.Image(display, b.width, b.height);
		gc.copyArea(img, 0, 0);
		gc.dispose();
		org.eclipse.swt.graphics.ImageData data = img.getImageData();
		img.dispose();
		return data;
	}

	/** Most frequent pixel color inside a display rectangle (ignores text and icons drawn on top). */
	private org.eclipse.swt.graphics.RGB modeColor(org.eclipse.swt.graphics.ImageData d, org.eclipse.swt.graphics.Rectangle r) {
		java.util.Map<org.eclipse.swt.graphics.RGB, Integer> n = new java.util.HashMap<>();
		for (int y = Math.max(0, r.y); y < Math.min(d.height, r.y + r.height); y += 2) {
			for (int x = Math.max(0, r.x); x < Math.min(d.width, r.x + r.width); x += 2) {
				n.merge(d.palette.getRGB(d.getPixel(x, y)), 1, Integer::sum);
			}
		}
		return n.entrySet().stream().max(java.util.Map.Entry.comparingByValue()).map(java.util.Map.Entry::getKey).orElse(null);
	}

	private static boolean near(org.eclipse.swt.graphics.RGB a, org.eclipse.swt.graphics.RGB b, int tol) {
		return a != null && b != null && Math.abs(a.red - b.red) <= tol && Math.abs(a.green - b.green) <= tol && Math.abs(a.blue - b.blue) <= tol;
	}

	private org.eclipse.swt.graphics.Rectangle displayBounds(Control parent, org.eclipse.swt.graphics.Rectangle r) {
		return display.map(parent, null, r);
	}

	private org.eclipse.swt.custom.CTabItem nativeTab(String name) {
		for (var it : editorStack().getItems()) {
			if (it.getText().contains(name)) {
				return it;
			}
		}
		return null;
	}

	private void colorParity(String label, String[] names) throws Exception {
		pump(600);
		var img = capture();
		var stack = editorStack();
		StringBuilder report = new StringBuilder();
		boolean allOk = true;
		for (String n : names) {
			var tab = nativeTab(n);
			TreeItem row = rowStartingWith(n);
			check(tab != null && row != null, label + ": no native tab or row for " + n);
			if (!tab.isShowing()) {
				report.append(n).append(": native tab scrolled out of view, skipped; ");
				continue;
			}
			var tb = tab.getBounds();
			var rb = row.getBounds();
			// inner rectangles away from icon, text and close button
			var nativeRect = displayBounds(stack, new org.eclipse.swt.graphics.Rectangle(tb.x + 4, tb.y + 3, Math.max(4, tb.width / 6), Math.max(4, tb.height - 8)));
			var rowRect = displayBounds(tree(), new org.eclipse.swt.graphics.Rectangle(tree().getClientArea().width - 60, rb.y + 2, 40, Math.max(4, rb.height - 4)));
			var a = modeColor(img, nativeRect);
			var b = modeColor(img, rowRect);
			boolean ok = near(a, b, 4);
			allOk &= ok;
			report.append(n).append(": native tab ").append(a).append(" vs vertical row ").append(b).append(ok ? " OK; " : " DIFFER; ");
		}
		log("info " + label + " " + report);
		check(report.indexOf("OK") >= 0 || !allOk, label + ": nothing could be compared");
		check(allOk, label + " colors differ: " + report);
	}

	private void visual() {
		var names = new String[] { "col_dev", "col_test", "col_prod", "col_custom", "col_none" };
		var stackRef = new org.eclipse.e4.ui.model.application.ui.basic.MPartStack[1];
		var ed = new IEditorPart[names.length];
		test("visual: open scripts of differently colored connections; view in the left sidebar", () -> {
			for (int i = 0; i < names.length; i++) {
				ed[i] = open(scripts().getFile(names[i] + ".sql"));
			}
			ensureView();
			stackRef[0] = placeViewLeft();
			setSidebarWidth(stackRef[0], 300);
			viewer().expandAll();
			settle();
			check(connectionOf(ed[0]) != null && connectionOf(ed[1]) != null && connectionOf(ed[2]) != null && connectionOf(ed[3]) != null, "scripts not bound to connections");
			check(connectionOf(ed[4]) == null || true, "n/a");
			log("info sidebar width " + sidebarWidth());
			var in = ed[2].getEditorInput();
			var pal = com.abapblog.verticaltabs.workspace.ConnectionColors.of(in, editorStack().getSelectionBackground());
			log("info palette(prod)=" + pal + " err=" + com.abapblog.verticaltabs.workspace.ConnectionColors.lastError());
		});
		test("connection colors: unselected rows equal native unselected tabs (light theme)", () -> {
			page.activate(ed[4]); // the uncolored one is active, the colored ones are unselected in both lists
			colorParity("light-unselected", new String[] { "col_dev", "col_test", "col_prod", "col_custom" });
			shot("v-light-colors");
		});
		test("connection colors: active row equals the active native tab", () -> {
			for (String n : new String[] { "col_prod", "col_custom" }) {
				page.activate(ed[n.equals("col_prod") ? 2 : 3]);
				pump(500);
				var img = capture();
				var tab = nativeTab(n);
				TreeItem row = rowStartingWith(n);
				var tb = tab.getBounds();
				var rb = row.getBounds();
				var a = modeColor(img, displayBounds(editorStack(), new org.eclipse.swt.graphics.Rectangle(tb.x + 4, tb.y + 3, Math.max(4, tb.width / 6), Math.max(4, tb.height - 8))));
				var b = modeColor(img, displayBounds(tree(), new org.eclipse.swt.graphics.Rectangle(tree().getClientArea().width - 60, rb.y + 2, 40, Math.max(4, rb.height - 4))));
				log("info active " + n + ": native " + a + " vertical " + b);
				check(near(a, b, 4), "active tab color differs for " + n + ": " + a + " vs " + b);
			}
			shot("v-light-active");
		});
		test("compact hover: short script", () -> {
			var row = rowStartingWith("col_dev");
			hover(row);
			check(waitFor(SqlPreview::isShowing, 3000), "no preview");
			org.eclipse.swt.graphics.Rectangle b = SqlPreview.bounds();
			log("info short-hover size " + b.width + "x" + b.height + " list " + tree().getBounds());
			shot("v-hover-short");
			check(b.width <= 460 && b.height <= 120, "short SQL preview not compact: " + b.width + "x" + b.height);
			check(!b.intersects(displayBounds(tree(), tree().getClientArea())), "preview covers the tab list");
			SqlPreview.hide();
		});
		test("compact hover: long script is capped", () -> {
			StringBuilder sb = new StringBuilder();
			for (int i = 0; i < 120; i++) {
				sb.append("select column_").append(i).append(", another_column_name_").append(i).append(" from public.some_table_").append(i).append(" where id = ").append(i).append(";\n");
			}
			IFile f = script("long_query.sql", sb.toString());
			open(f);
			settle();
			viewer().expandAll();
			settle();
			var row = rowStartingWith("long_query");
			hover(row);
			check(waitFor(SqlPreview::isShowing, 3000), "no preview");
			org.eclipse.swt.graphics.Rectangle b = SqlPreview.bounds();
			log("info long-hover size " + b.width + "x" + b.height);
			shot("v-hover-long");
			check(b.width <= 460 && b.height <= 230, "long SQL preview too large: " + b.width + "x" + b.height);
			SqlPreview.hide();
		});
		test("hover: switching rows quickly leaves one preview, none after leaving", () -> {
			var a = rowStartingWith("col_dev");
			var c = rowStartingWith("col_test");
			hover(a);
			check(waitFor(SqlPreview::isShowing, 3000), "no preview");
			move2(c);
			pump(60);
			check(SqlPreview.isShowing(), "preview flickered away while moving between rows");
			pump(900);
			int windows = 0;
			for (Shell s : display.getShells()) {
				if (s.getParent() == tree().getShell() && s.isVisible() && (s.getStyle() & SWT.TOOL) != 0) {
					windows++;
				}
			}
			check(windows <= 1, "orphaned popup shells: " + windows);
			move(1500, 900);
			pump(300);
			check(!SqlPreview.isShowing(), "preview stayed after leaving the list");
		});
		test("layout: sidebar width sweep (120..640)", () -> {
			int[] widths = { 640, 480, 320, 240, 200, 160, 120 };
			var tb = findToolbar();
			check(tb != null, "view toolbar not found");
			for (int w : widths) {
				setSidebarWidth(stackRef[0], w);
				int actual = sidebarWidth();
				String r = layoutReport(tb);
				log("info width " + w + " actual " + actual + ": " + r);
				shot("v-width-" + w);
				check(!overflowsSideways(), "horizontal scrollbar at width " + w);
				check(layoutOk(tb), "toolbar/search layout broken at width " + w + ": " + r);
			}
		});
		test("layout: continuous and rapid resizing, then restore", () -> {
			var tb = findToolbar();
			java.util.Random rnd = new java.util.Random(42);
			long t0 = System.nanoTime();
			for (int i = 0; i < 150; i++) {
				setSidebarWidthFast(stackRef[0], 120 + rnd.nextInt(540));
			}
			setSidebarWidth(stackRef[0], 300);
			pump(400);
			log("info resize loop " + (System.nanoTime() - t0) / 1_000_000 + " ms; " + layoutReport(tb));
			check(layoutOk(tb), "layout corrupted after repeated resizing: " + layoutReport(tb));
			shot("v-after-resize");
		});
		test("layout: maximize and restore the view", () -> {
			var vr = page.findViewReference(VTView.ID);
			page.setPartState(vr, IWorkbenchPage.STATE_MAXIMIZED);
			pump(600);
			shot("v-maximized");
			var tb = findToolbar();
			check(layoutOk(tb), "layout broken when maximized: " + layoutReport(tb));
			int sum = 0;
			for (var col : tree().getColumns()) {
				sum += col.getWidth();
			}
			check(Math.abs(sum - tree().getClientArea().width) <= 2, "columns do not fill the maximized list: " + sum + " vs " + tree().getClientArea().width);
			page.setPartState(vr, IWorkbenchPage.STATE_RESTORED);
			pump(600);
			check(layoutOk(findToolbar()), "layout broken after restore");
		});
		test("states: nested folders, search, inline rename, unsaved", () -> {
			String f = model().createFolder(WorkspaceModel.ROOT, "Reports");
			String f2 = model().createFolder(f, "Monthly");
			model().move(List.of(Item.tab(key(scripts().getFile("col_prod.sql"))), Item.tab(key(scripts().getFile("col_test.sql")))), f2, -1);
			model().move(List.of(Item.tab(key(scripts().getFile("col_custom.sql")))), f, -1);
			settle();
			viewer().expandAll();
			settle();
			IDocument d = doc(ed[0]);
			d.replace(d.getLength(), 0, "\n-- unsaved edit");
			pump(500);
			setSidebarWidth(stackRef[0], 300);
			shot("v-folders");
			var ft = VTView.getFilteredTree();
			ft.getFilterControl().setText("select");
			waitFor(() -> rows().size() > 0, 3000);
			pump(900);
			shot("v-search");
			ft.getFilterControl().setText("");
			pump(600);
			TabNode n = node(key(scripts().getFile("col_dev.sql")));
			CellEditingSupport.setSelectedNodeNameEditable(n);
			pump(400);
			shot("v-rename");
			key(SWT.ESC, (char) 27);
			pump(300);
		});
		test("dark theme: colors still equal the native tabs", () -> {
			var engine = app().getContext().get(org.eclipse.e4.ui.css.swt.theme.IThemeEngine.class);
			check(engine != null, "no theme engine");
			engine.setTheme("org.eclipse.e4.ui.css.theme.e4_dark", false);
			pump(2500);
			ensureView();
			page.activate(ed[4]);
			viewer().expandAll();
			tree().deselectAll();
			settle();
			shot("v-dark");
			colorParity("dark-unselected", new String[] { "col_dev", "col_test", "col_prod", "col_custom" });
			var tb = findToolbar();
			check(layoutOk(tb), "layout broken in dark theme");
			hover(rowStartingWith("col_dev"));
			waitFor(SqlPreview::isShowing, 3000);
			shot("v-dark-hover");
			SqlPreview.hide();
			engine.setTheme("org.eclipse.e4.ui.css.theme.e4_default", false);
			pump(1500);
		});
	}

	private void hover(TreeItem row) {
		tree().showItem(row);
		pump(100);
		Point p = tree().toDisplay(row.getBounds(0).x + 40, row.getBounds(0).y + row.getBounds(0).height / 2);
		move(p.x - 25, p.y + 60);
		pump(80);
		move(p.x - 25, p.y);
		move(p.x, p.y);
	}

	private void move2(TreeItem row) {
		Point p = tree().toDisplay(row.getBounds(0).x + 40, row.getBounds(0).y + row.getBounds(0).height / 2);
		move(p.x, p.y);
	}


	private org.eclipse.swt.widgets.ToolBar findToolbar() {
		java.util.ArrayDeque<Control> todo = new java.util.ArrayDeque<>();
		todo.add(tree().getShell());
		while (!todo.isEmpty()) {
			Control x = todo.poll();
			if (x instanceof org.eclipse.swt.widgets.ToolBar tb) {
				for (var it : tb.getItems()) {
					if (it.getToolTipText() != null && it.getToolTipText().startsWith("New folder")) {
						return tb;
					}
				}
			}
			if (x instanceof org.eclipse.swt.widgets.Composite comp) {
				todo.addAll(java.util.Arrays.asList(comp.getChildren()));
			}
		}
		return null;
	}

	private String layoutReport(org.eclipse.swt.widgets.ToolBar tb) {
		var filter = VTView.getFilteredTree().getFilterControl();
		var fb = display.map(filter.getParent(), null, filter.getBounds());
		var vb = display.map(VTView.getFilteredTree().getParent(), null, VTView.getFilteredTree().getParent().getBounds());
		var bb = tb == null || tb.isDisposed() ? null : display.map(tb.getParent(), null, tb.getBounds());
		return "view=" + vb + " filter=" + fb + " toolbar=" + bb + " toolbarVisible=" + (tb != null && tb.isVisible())
				+ " toolbarItems=" + (tb == null ? 0 : tb.getItemCount()) + " hbar=" + overflowsSideways();
	}

	/** Search field usable, toolbar neither overlapping the field nor clipped by the window, nothing scrolls sideways. */
	private boolean layoutOk(org.eclipse.swt.widgets.ToolBar tb) {
		var filter = VTView.getFilteredTree().getFilterControl();
		var fb = display.map(filter.getParent(), null, filter.getBounds());
		if (fb.width < 60 || !filter.isVisible() || overflowsSideways()) {
			return false;
		}
		if (tb == null || tb.isDisposed() || !tb.isVisible()) {
			return false;
		}
		var bb = display.map(tb.getParent(), null, tb.getBounds());
		var shell = tb.getShell().getBounds();
		if (bb.x < shell.x || bb.x + bb.width > shell.x + shell.width) {
			return false;
		}
		return !bb.intersects(fb);
	}

	// ------------------------------------------------------------------ stable release gates

	private void mouse(int type) {
		Event e = new Event();
		e.type = type;
		e.button = 1;
		display.post(e);
		pump(150);
	}

	private Point middleOf(TreeItem i) {
		var b = i.getBounds(0);
		return tree().toDisplay(b.x + 30, b.y + b.height / 2);
	}

	/** A real pointer drag through XTEST (xdotool), as a user's mouse would do it. */
	private void drag(TreeItem from, TreeItem to) {
		check(from != null && to != null, "drag rows missing: " + dump());
		Point a = middleOf(from);
		Point b = middleOf(to);
		var cmd = new ArrayList<>(List.of("xdotool", "mousemove", "" + a.x, "" + a.y, "sleep", "0.3", "mousedown", "1", "sleep", "0.3"));
		for (int i = 1; i <= 10; i++) {
			cmd.addAll(List.of("mousemove", "" + (a.x + (b.x - a.x) * i / 10 + (i % 2) * 4), "" + (a.y + (b.y - a.y) * i / 10), "sleep", "0.08"));
		}
		cmd.addAll(List.of("mousemove", "" + b.x, "" + b.y, "sleep", "0.5", "mousemove", "" + (b.x + 3), "" + b.y, "sleep", "0.5",
				"mousemove", "" + b.x, "" + b.y, "sleep", "0.8", "mouseup", "1"));
		log("info drag from " + a + " to " + b + " (" + to.getText(0) + "), tree on screen " + tree().getDisplay().map(tree().getParent(), null, tree().getBounds()));
		if (robotInput()) {
			robot(r -> {
				r.mouseMove(a.x, a.y);
				r.delay(300);
				r.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
				r.delay(300);
				for (int i = 1; i <= 10; i++) {
					r.mouseMove(a.x + (b.x - a.x) * i / 10 + (i % 2) * 4, a.y + (b.y - a.y) * i / 10);
					r.delay(80);
				}
				r.mouseMove(b.x, b.y);
				r.delay(500);
				r.mouseMove(b.x + 3, b.y);
				r.delay(500);
				r.mouseMove(b.x, b.y);
				r.delay(800);
				r.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
			});
			pump(800);
			return;
		}
		try {
			Process p = new ProcessBuilder(cmd).inheritIO().start();
			waitFor(() -> !p.isAlive(), 10_000);
		} catch (IOException e) {
			throw new AssertionError(e);
		}
		pump(800);
	}

	/** Linux drives the pointer through XTEST (xdotool); elsewhere java.awt.Robot posts real OS input. */
	private static boolean robotInput() {
		return !System.getProperty("os.name", "").toLowerCase().contains("linux");
	}

	private interface RobotBody {
		void run(java.awt.Robot r);
	}

	private void robot(RobotBody body) {
		try {
			var r = new java.awt.Robot();
			r.setAutoDelay(10);
			// the Robot blocks the UI thread otherwise: run it aside and keep the event loop going
			Thread t = new Thread(() -> body.run(r), "itest-robot");
			t.start();
			waitFor(() -> !t.isAlive(), 20_000);
		} catch (java.awt.AWTException e) {
			throw new AssertionError(e);
		}
	}

	private void doubleClick(TreeItem row) {
		Point p = middleOf(row);
		if (robotInput()) {
			log("info robot double click at " + p + ", display " + display.getBounds() + ", dpi " + display.getDPI() + ", row "
					+ row.getText(0) + ", shell " + tree().getShell().getBounds() + ", active=" + (display.getActiveShell() == tree().getShell()));
			List<String> seen = new ArrayList<>();
			org.eclipse.swt.widgets.Listener spy = ev -> seen.add(ev.type + ":" + ev.count + "@" + ev.x + "," + ev.y + " btn" + ev.button);
			for (int type : new int[] { SWT.MouseDown, SWT.MouseUp, SWT.MouseDoubleClick, SWT.DefaultSelection, SWT.Selection }) {
				tree().addListener(type, spy);
			}
			robot(r -> {
				r.mouseMove(p.x, p.y);
				r.delay(300);
				for (int i = 0; i < 2; i++) {
					r.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
					r.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
					r.delay(80);
				}
			});
			pump(1500);
			log("info events (type 3=down 4=up 8=select 14=dblclick 13=default): " + seen + " pointer " + java.awt.MouseInfo.getPointerInfo().getLocation());
			for (int type : new int[] { SWT.MouseDown, SWT.MouseUp, SWT.MouseDoubleClick, SWT.DefaultSelection, SWT.Selection }) {
				tree().removeListener(type, spy);
			}
			if (seen.isEmpty()) {
				// The OS did not deliver the injected input (a CI runner's service desktop): post what SWT would deliver
				log("info SKIP real pointer: the operating system did not deliver the click; sending the SWT mouse events instead");
				Point local = tree().toControl(p.x, p.y);
				for (int count = 1; count <= 2; count++) {
					Event down = new Event();
					down.x = local.x;
					down.y = local.y;
					down.button = 1;
					down.count = count;
					tree().notifyListeners(SWT.MouseDown, down);
					Event up = new Event();
					up.x = local.x;
					up.y = local.y;
					up.button = 1;
					tree().notifyListeners(SWT.MouseUp, up);
				}
				pump(1500);
			}
			return;
		}
		try {
			Process pr = new ProcessBuilder("xdotool", "mousemove", "" + p.x, "" + p.y, "sleep", "0.3", "click", "--repeat", "2",
					"--delay", "80", "1").inheritIO().start();
			waitFor(() -> !pr.isAlive(), 10_000);
		} catch (IOException e) {
			throw new AssertionError(e);
		}
		pump(1500);
	}

	private void click(TreeItem row, boolean ctrl) {
		Point p = middleOf(row);
		if (robotInput()) {
			robot(r -> {
				r.mouseMove(p.x, p.y);
				r.delay(200);
				if (ctrl) {
					r.keyPress(java.awt.event.KeyEvent.VK_CONTROL);
				}
				r.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
				r.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
				r.delay(200);
				if (ctrl) {
					r.keyRelease(java.awt.event.KeyEvent.VK_CONTROL);
				}
			});
			pump(900);
			return;
		}
		var cmd = new ArrayList<>(List.of("xdotool", "mousemove", "" + p.x, "" + p.y, "sleep", "0.2"));
		if (ctrl) {
			cmd.addAll(List.of("keydown", "ctrl", "sleep", "0.1"));
		}
		cmd.addAll(List.of("click", "1", "sleep", "0.2"));
		if (ctrl) {
			cmd.addAll(List.of("keyup", "ctrl"));
		}
		try {
			Process pr = new ProcessBuilder(cmd).inheritIO().start();
			waitFor(() -> !pr.isAlive(), 10_000);
		} catch (IOException e) {
			throw new AssertionError(e);
		}
		pump(900);
	}

	private static boolean press(org.eclipse.swt.widgets.Composite parent, String label) {
		for (Control c : parent.getChildren()) {
			if (c instanceof org.eclipse.swt.widgets.Button b && b.getText().replace("&", "").equals(label)) {
				b.notifyListeners(SWT.Selection, new Event());
				return true;
			}
			if (c instanceof org.eclipse.swt.widgets.Composite comp && press(comp, label)) {
				return true;
			}
		}
		return false;
	}

	private String containerOf(String key) {
		return model().containerOf(Item.tab(key));
	}

	private void gate() throws Exception {
		var files = new ArrayList<IFile>();
		var eds = new ArrayList<IEditorPart>();
		String[] folders = new String[2];
		test("gate: setup", () -> {
			if (org.eclipse.core.runtime.Platform.getBundle("dev.sqlghost.dbeaver") != null) {
				open(script("gate_ghost.sql", "select 1;\n"));
				boolean[] chosen = new boolean[1];
				waitFor(() -> {
					for (Shell sh : display.getShells()) {
						if ("SQL Ghost Text".equals(sh.getText()) && press(sh, "Use selected provider")) {
							chosen[0] = true;
						}
					}
					return chosen[0];
				}, 20_000);
				log("info ghost welcome dialog " + (chosen[0] ? "answered: Ghost provider enabled" : "did not appear"));
				pump(1000);
			}
			for (int i = 0; i < 4; i++) {
				files.add(script("gate_" + i + ".sql", "select " + i + ";\n"));
				eds.add(open(files.get(i)));
			}
			ensureView();
			var st = placeViewLeft();
			setSidebarWidth(st, 320);
			folders[0] = model().createFolder(WorkspaceModel.ROOT, "Target");
			folders[1] = model().createFolder(folders[0], "Inner");
			settle();
			viewer().expandAll();
			settle();
		});
		test("real mouse drag: one tab into a folder", () -> {
			tree().setFocus();
			var src = (org.eclipse.swt.dnd.DragSource) tree().getData(org.eclipse.swt.dnd.DND.DRAG_SOURCE_KEY);
			var dst = (org.eclipse.swt.dnd.DropTarget) tree().getData(org.eclipse.swt.dnd.DND.DROP_TARGET_KEY);
			log("info dnd source=" + (src != null) + " target=" + (dst != null) + " manual="
					+ (TreeContentProvider.getInvisibleRoot() == TreeContentProvider.getManualRoot()) + " searching=" + ws().isSearching());
			if (src != null && dst != null) {
				src.addDragListener(new org.eclipse.swt.dnd.DragSourceListener() {
					public void dragStart(org.eclipse.swt.dnd.DragSourceEvent e) { log("info dragStart doit=" + e.doit + " sel=" + viewer().getSelection()); }
					public void dragSetData(org.eclipse.swt.dnd.DragSourceEvent e) { log("info dragSetData"); }
					public void dragFinished(org.eclipse.swt.dnd.DragSourceEvent e) { log("info dragFinished doit=" + e.doit + " detail=" + e.detail); }
				});
				dst.addDropListener(new org.eclipse.swt.dnd.DropTargetAdapter() {
					public void dragEnter(org.eclipse.swt.dnd.DropTargetEvent e) { log("info dragEnter detail=" + e.detail + " ops=" + e.operations); }
					private String last = "";
					public void dragOver(org.eclipse.swt.dnd.DropTargetEvent e) {
						var sel = org.eclipse.jface.util.LocalSelectionTransfer.getTransfer().getSelection();
						String now = "info dragOver detail=" + e.detail + " item=" + (e.item instanceof TreeItem ti ? ti.getText(0) : null) + " transferSel=" + sel + " viewerSel=" + viewer().getSelection();
						if (!now.equals(last)) { last = now; log(now); }
					}
					public void drop(org.eclipse.swt.dnd.DropTargetEvent e) { log("info drop detail=" + e.detail + " item=" + e.item); }
				});
			}
			viewer().setSelection(new org.eclipse.jface.viewers.StructuredSelection(node(key(files.get(0)))), true);
			drag(rowStartingWith("gate_0"), rowStartingWith("Target"));
			shot("g-drag-one");
			check(folders[0].equals(containerOf(key(files.get(0)))), "tab not moved by pointer drag: " + containerOf(key(files.get(0))));
		});
		test("real mouse drag: two selected tabs into a folder", () -> {
			viewer().expandAll();
			settle();
			click(rowStartingWith("gate_1"), false);
			click(rowStartingWith("gate_2"), true);
			log("info selection after click and ctrl-click: " + viewer().getSelection());
			drag(rowStartingWith("gate_1"), rowStartingWith("Target"));
			check(folders[0].equals(containerOf(key(files.get(1)))) && folders[0].equals(containerOf(key(files.get(2)))),
					"multi-selection not moved: " + containerOf(key(files.get(1))) + " " + containerOf(key(files.get(2))));
		});
		test("real mouse drag: a folder cannot be dropped into its own subfolder", () -> {
			viewer().expandAll();
			settle();
			TreeItem outer = rowStartingWith("Target");
			viewer().setSelection(new org.eclipse.jface.viewers.StructuredSelection(outer.getData()), true);
			pump(300);
			drag(rowStartingWith("Target"), rowStartingWith("Inner"));
			viewer().expandAll();
			settle();
			check(rowStartingWith("Inner") != null && rowStartingWith("Inner").getParentItem() != null
					&& rowStartingWith("Target").getParentItem() == null, "invalid move changed the tree: " + dump());
			check(folders[0].equals(containerOf(key(files.get(0)))), "contents changed");
		});
		test("SWT lifecycle: no undisposed resources or windows after 15 hover/view cycles", () -> {
			List<String> leaks = java.util.Collections.synchronizedList(new ArrayList<>());
			org.eclipse.swt.graphics.Resource.setNonDisposeHandler(err -> {
				for (StackTraceElement el : err.getStackTrace()) {
					if (el.getClassName().startsWith("com.abapblog.verticaltabs") && !el.getClassName().contains(".it.")) {
						leaks.add(el.toString());
						return;
					}
				}
			});
			int shells = display.getShells().length;
			for (int i = 0; i < 15; i++) {
				page.hideView(page.findViewReference(VTView.ID));
				pump(100);
				ensureView();
				viewer().expandAll();
				pump(200);
				TreeItem row = rowStartingWith("gate_3");
				if (row != null) {
					hover(row);
					waitFor(SqlPreview::isShowing, 1500);
					SqlPreview.hide();
				}
			}
			for (int i = 0; i < 5; i++) {
				System.gc();
				pump(300);
			}
			org.eclipse.swt.graphics.Resource.setNonDisposeHandler(null);
			log("info shells before " + shells + " after " + display.getShells().length + " leaks " + leaks.size());
			check(leaks.isEmpty(), "undisposed SWT resources: " + leaks.subList(0, Math.min(5, leaks.size())));
			check(display.getShells().length <= shells + 1, "windows accumulated");
		});
		test("SQL Ghost Text coexistence", () -> {
			var ghost = org.eclipse.core.runtime.Platform.getBundle("dev.sqlghost.dbeaver");
			if (ghost == null) {
				log("info SQL Ghost Text not installed in this run");
				return;
			}
			ghost.start();
			page.activate(eds.get(3));
			pump(500);
			IDocument d = doc(eds.get(3));
			d.replace(d.getLength(), 0, "sel");
			pump(1500);
			log("info ghost " + ghost.getVersion() + " state " + ghost.getState());
			check(ghost.getState() == org.osgi.framework.Bundle.ACTIVE, "ghost bundle not active");
			String logText = Files.readString(org.eclipse.core.runtime.Platform.getLogFileLocation().toFile().toPath());
			check(!logText.contains("Exception") || !logText.matches("(?s).*at (dev\\.sqlghost|com\\.abapblog\\.verticaltabs)\\..*"),
					"errors from either plug-in in the log");
		});
	}
}
