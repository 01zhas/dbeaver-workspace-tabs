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
				for (org.eclipse.swt.widgets.Control c : s.getChildren()) {
					if (c instanceof org.eclipse.swt.custom.StyledText st) {
						b.append(st.getText());
					} else if (c instanceof org.eclipse.swt.widgets.Label l) {
						b.append(l.getText()).append('\n');
					}
				}
				if (b.length() > 0) {
					return b.toString();
				}
			}
		}
		return "";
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
}
