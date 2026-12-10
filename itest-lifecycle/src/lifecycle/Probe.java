package lifecycle;

import java.io.ByteArrayInputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IResourceChangeEvent;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.resources.WorkspaceJob;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IEditorReference;
import org.eclipse.ui.IFileEditorInput;
import org.eclipse.ui.IStartup;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.ide.IDE;

/**
 * Measures what native resource operations cost the UI thread, with or without any other plug-in installed.
 * It uses only platform APIs. Sizes (open editors) come from the file $LIFECYCLE_OUT/sizes.
 */
public class Probe implements IStartup {
	private Path out;
	private Display display;
	private IWorkbenchPage page;
	private Thread ui;
	private boolean firstLaunch;

	// watchdog
	private volatile boolean running = true;
	private final AtomicLong pendingSince = new AtomicLong();
	private final AtomicLong maxStall = new AtomicLong();
	private final AtomicLong blocked = new AtomicLong();
	private final Map<String, Integer> samples = new TreeMap<>();
	private volatile String operation = "";
	private int dumps;
	private final AtomicInteger resourceEvents = new AtomicInteger();

	@Override
	public void earlyStartup() {
		String dir = System.getenv("LIFECYCLE_OUT");
		if (dir == null) {
			return;
		}
		out = Path.of(dir);
		display = Display.getDefault();
		Thread t = new Thread(() -> {
			sleep(15000);
			display.asyncExec(this::run);
		}, "lifecycle-probe");
		t.setDaemon(true);
		t.start();
	}

	private static void sleep(long ms) {
		try {
			Thread.sleep(ms);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private void log(String s) {
		try {
			Files.writeString(out.resolve("probe.txt"), s + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	private void watch() {
		long lastDump = 0;
		while (running) {
			long since = pendingSince.get();
			long now = System.nanoTime();
			if (since == 0) {
				pendingSince.set(now);
				display.asyncExec(() -> {
					long ms = (System.nanoTime() - pendingSince.get()) / 1_000_000;
					maxStall.accumulateAndGet(ms, Math::max);
					if (ms > 50) {
						blocked.addAndGet(ms);
					}
					pendingSince.set(0);
				});
			} else if (now - since > 100_000_000L) {
				sample();
				if (now - since > 2_000_000_000L && dumps < 8 && now - lastDump > 10_000_000_000L) {
					lastDump = now;
					dump();
				}
			}
			sleep(20);
		}
	}

	/** Where the UI thread is while it does not answer. */
	private void sample() {
		StackTraceElement[] stack = ui.getStackTrace();
		if (stack.length == 0) {
			return;
		}
		String own = "";
		for (StackTraceElement e : stack) {
			if (e.getClassName().startsWith("com.abapblog")) {
				own = " <- " + e.getClassName().substring(e.getClassName().lastIndexOf('.') + 1) + "." + e.getMethodName();
				break;
			}
		}
		synchronized (samples) {
			samples.merge(operation + " | " + stack[0].getClassName() + "." + stack[0].getMethodName() + own, 1, Integer::sum);
		}
	}

	private void dump() {
		StringBuilder b = new StringBuilder("UI unresponsive during: " + operation + "\n");
		for (ThreadInfo t : ManagementFactory.getThreadMXBean().dumpAllThreads(true, true)) {
			b.append('"').append(t.getThreadName()).append("\" ").append(t.getThreadState());
			if (t.getLockName() != null) {
				b.append(" on ").append(t.getLockName()).append(" owned by ").append(t.getLockOwnerName());
			}
			b.append('\n');
			for (StackTraceElement e : t.getStackTrace()) {
				b.append("    at ").append(e).append('\n');
			}
		}
		try {
			Files.writeString(out.resolve("threads-" + (++dumps) + ".txt"), b);
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	private void pump(long ms) {
		long end = System.currentTimeMillis() + ms;
		while (System.currentTimeMillis() < end) {
			if (!display.readAndDispatch()) {
				sleep(2);
			}
		}
	}

	private interface Op {
		void run(IProgressMonitor monitor) throws Exception;
	}

	private interface Done {
		boolean done() throws Exception;
	}

	/** Runs the operation the way DBeaver does (a workspace job), then waits until the editors reflect it. */
	private void measure(String name, Op op, Done expected) throws Exception {
		pump(1500);
		operation = name;
		maxStall.set(0);
		blocked.set(0);
		resourceEvents.set(0);
		long t0 = System.nanoTime();
		WorkspaceJob job = new WorkspaceJob(name) {
			@Override
			public IStatus runInWorkspace(IProgressMonitor monitor) {
				try {
					op.run(monitor);
					return Status.OK_STATUS;
				} catch (Exception e) {
					return Status.error(e.toString(), e);
				}
			}
		};
		job.setRule(ResourcesPlugin.getWorkspace().getRoot());
		job.schedule();
		long limit = System.currentTimeMillis() + 600_000;
		boolean done = false;
		while (System.currentTimeMillis() < limit) {
			if (!display.readAndDispatch()) {
				sleep(2);
			}
			if (job.getState() == org.eclipse.core.runtime.jobs.Job.NONE && expected.done()) {
				done = true;
				break;
			}
		}
		long ms = (System.nanoTime() - t0) / 1_000_000;
		pump(700); // deferred work posted by the operation
		String result = job.getResult() == null ? "job not finished" : job.getResult().isOK() ? "ok" : job.getResult().getMessage();
		log(String.format("OP %-34s done=%s %6d ms  maxStall %6d ms  blocked %6d ms  resourceEvents %d  %s", name, done, ms,
				maxStall.get(), blocked.get(), resourceEvents.get(), result));
		operation = "";
	}

	private int editorsUnder(String path) {
		int n = 0;
		for (IEditorReference r : page.getEditorReferences()) {
			try {
				if (r.getEditorInput() instanceof IFileEditorInput f && f.getFile().getFullPath().toString().startsWith(path)) {
					n++;
				}
			} catch (Exception e) {
				log("INFO editor input: " + e);
			}
		}
		return n;
	}

	private static IFile file(IFolder folder, String name) throws Exception {
		IFile f = folder.getFile(name);
		if (!f.exists()) {
			f.create(new ByteArrayInputStream(("-- " + name + "\nselect 1;\n").getBytes(StandardCharsets.UTF_8)), true, null);
		}
		return f;
	}

	private static IFolder folder(IProject p, String path) throws Exception {
		IFolder f = p.getFolder("Scripts");
		for (String part : path.split("/")) {
			f = f.getFolder(part);
			if (!f.exists()) {
				f.create(true, true, null);
			}
		}
		return f;
	}

	private void run() {
		ui = Thread.currentThread();
		Thread watchdog = new Thread(this::watch, "lifecycle-watchdog");
		watchdog.setDaemon(true);
		watchdog.start();
		try {
			page = PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
			ResourcesPlugin.getWorkspace().addResourceChangeListener(e -> resourceEvents.incrementAndGet(),
					IResourceChangeEvent.POST_CHANGE);
			boolean tabs = false;
			try {
				page.showView("com.abapblog.verticaltabs.view");
				tabs = true;
			} catch (Exception e) {
				// baseline: not installed
			}
			log("# workspace tabs view: " + tabs);
			String sizes = Files.readString(out.resolve("sizes")).trim();
			if (sizes.equals("flow")) {
				flow();
			} else if (sizes.startsWith("flow-bulk")) {
				bulk(100);
			} else {
				for (String size : sizes.split("\\s+")) {
					scenario(Integer.parseInt(size));
				}
			}
		} catch (Throwable t) {
			StringBuilder b = new StringBuilder("FAIL probe: " + t);
			for (StackTraceElement e : t.getStackTrace()) {
				b.append("\n    at ").append(e);
			}
			log(b.toString());
		} finally {
			running = false;
			synchronized (samples) {
				samples.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(40)
						.forEach(e -> log("SAMPLE " + e.getValue() + "  " + e.getKey()));
			}
			if (!firstLaunch) {
				log("# DONE");
			}
		}
	}

	// ------------------------------------------------------------- DBeaver's own rename and delete dialogs

	/** key "drag": drop the row onto the row named by newName; otherwise press the key and answer the dialog. */
	private void operate(org.eclipse.ui.IViewPart explorer, String name, String row, String key, String newName, Done expected)
			throws Exception {
		page.activate(explorer);
		var viewer = (org.eclipse.jface.viewers.TreeViewer) explorer.getClass().getMethod("getNavigatorViewer").invoke(explorer);
		org.eclipse.swt.widgets.TreeItem item = null;
		for (int attempt = 0; attempt < 40 && item == null; attempt++) {
			item = find(viewer.getTree().getItems(), row);
			if (item == null) {
				pump(500);
			}
		}
		if (item == null) {
			log("FAIL " + name + ": no row " + row);
			return;
		}
		viewer.getTree().setSelection(item);
		org.eclipse.swt.widgets.Event selected = new org.eclipse.swt.widgets.Event();
		selected.item = item;
		viewer.getTree().notifyListeners(org.eclipse.swt.SWT.Selection, selected);
		viewer.getTree().setFocus();
		pump(1500);
		var main = display.getActiveShell();
		boolean[] answered = { false };
		long[] t0 = { 0 };
		Runnable[] answer = new Runnable[1];
		answer[0] = () -> {
			var shell = display.getActiveShell();
			if (shell == null || shell == main) {
				display.timerExec(200, answer[0]);
				return;
			}
			List<org.eclipse.swt.widgets.Control> controls = new ArrayList<>();
			flatten(shell, controls);
			org.eclipse.swt.widgets.Button ok = null;
			List<String> buttons = new ArrayList<>();
			for (var c : controls) {
				if (newName != null && !key.equals("drag") && c instanceof org.eclipse.swt.widgets.Text text && text.getEditable()) {
					text.setText(newName);
				}
				if (c instanceof org.eclipse.swt.widgets.Button b && (b.getStyle() & org.eclipse.swt.SWT.PUSH) != 0) {
					buttons.add(b.getText());
					String label = b.getText().replace("&", "");
					if (ok == null && (label.equals("OK") || label.equals("Yes") || label.equals("Delete") || label.equals("Rename"))) {
						ok = b;
					}
				}
			}
			log("#   dialog '" + shell.getText() + "' buttons " + buttons);
			if (ok != null) {
				answered[0] = true;
				maxStall.set(0);
				blocked.set(0);
				resourceEvents.set(0);
				operation = name;
				t0[0] = System.nanoTime();
				ok.notifyListeners(org.eclipse.swt.SWT.Selection, new org.eclipse.swt.widgets.Event());
			}
			if (!shell.isDisposed()) {
				display.timerExec(1000, answer[0]); // a second confirmation may follow
			}
		};
		display.timerExec(1500, answer[0]);
		if (key.equals("drag")) {
			org.eclipse.swt.widgets.TreeItem target = find(viewer.getTree().getItems(), newName);
			viewer.getTree().showItem(item);
			var from = viewer.getTree().toDisplay(item.getBounds().x + 20, item.getBounds().y + item.getBounds().height / 2);
			var to = viewer.getTree().toDisplay(target.getBounds().x + 20, target.getBounds().y + target.getBounds().height / 2);
			maxStall.set(0);
			operation = name;
			answered[0] = true;
			t0[0] = System.nanoTime();
			new ProcessBuilder("xdotool", "mousemove", "" + from.x, "" + from.y, "sleep", "0.3", "mousedown", "1", "sleep", "0.3",
					"mousemove", "" + (from.x + 30), "" + (from.y + 8), "sleep", "0.3", "mousemove", "" + to.x, "" + to.y, "sleep", "0.5",
					"mouseup", "1").inheritIO().start();
		} else {
			new ProcessBuilder("xdotool", "key", key).inheritIO().start();
		}
		long limit = System.currentTimeMillis() + 30_000;
		boolean done = false;
		while (System.currentTimeMillis() < limit && !done) {
			if (!display.readAndDispatch()) {
				sleep(2);
			}
			done = answered[0] && expected.done();
		}
		long ms = t0[0] == 0 ? -1 : (System.nanoTime() - t0[0]) / 1_000_000;
		display.timerExec(-1, answer[0]);
		pump(2000);
		log(String.format("OP %-24s done=%s %6d ms  maxStall %5d ms", name, done, ms, maxStall.get()));
		state();
		new ProcessBuilder("scrot", "-o", out.resolve("shot-" + name.replace(' ', '-') + ".png").toString()).inheritIO().start().waitFor();
		operation = "";
	}

	private static void flatten(org.eclipse.swt.widgets.Composite c, List<org.eclipse.swt.widgets.Control> into) {
		for (var child : c.getChildren()) {
			into.add(child);
			if (child instanceof org.eclipse.swt.widgets.Composite inner) {
				flatten(inner, into);
			}
		}
	}

	private org.eclipse.swt.widgets.TreeItem find(org.eclipse.swt.widgets.TreeItem[] items, String name) {
		for (var item : items) {
			if (item.getText().startsWith(name)) {
				return item;
			}
			String text = item.getText();
			if (!item.getExpanded() && (text.startsWith("General") || text.startsWith("Scripts") || text.equals("ui") || text.equals("src") || text.equals("sub") || text.equals("renamed")
					|| text.equals("move") || text.equals("del"))) {
				org.eclipse.swt.widgets.Event event = new org.eclipse.swt.widgets.Event();
				event.item = item;
				item.getParent().notifyListeners(org.eclipse.swt.SWT.Expand, event);
				item.setExpanded(true);
				pump(1000);
			}
			var found = find(item.getItems(), name);
			if (found != null) {
				return found;
			}
		}
		return null;
	}

	// ------------------------------------------------------------- the daily-use flow, after a restart

	private static final String UI = "/General/Scripts/ui/";
	private static final String[] FLOW_FILES = { "src/s0", "src/s1", "src/s2", "src/sub/n0", "src/sub/n1", "move/m0", "move/m1",
			"del/d0", "del/d1" };

	private void flow() throws Exception {
		IProject p = ResourcesPlugin.getWorkspace().getRoot().getProject("General");
		p.refreshLocal(IResource.DEPTH_INFINITE, null);
		boolean tabs = page.findView("com.abapblog.verticaltabs.view") != null;
		if (!Files.exists(out.resolve("second-launch"))) {
			for (String f : FLOW_FILES) {
				IDE.openEditor(page, p.getFile("Scripts/ui/" + f + ".sql"), "org.jkiss.dbeaver.ui.editors.sql.SQLEditor", true);
				pump(500);
			}
			if (tabs) {
				Object model = model();
				Object group = call(model, "createFolder", "", "Reports");
				List<Object> items = new ArrayList<>();
				Class<?> item = model.getClass().getClassLoader().loadClass(model.getClass().getName() + "$Item");
				var tabItem = item.getMethod("tab", String.class);
				for (String f : new String[] { "src/s0", "src/sub/n0", "move/m0" }) {
					items.add(tabItem.invoke(null, "file:" + UI + f + ".sql"));
				}
				model.getClass().getMethod("move", List.class, String.class, int.class).invoke(model, items, group, -1);
				for (String f : new String[] { "src/s0", "src/sub/n0", "move/m0", "del/d0" }) {
					call(model, "setPinned", "file:" + UI + f + ".sql", true);
				}
				call(model, "setAlias", "file:" + UI + "src/s1.sql", "Alias one");
				call(model, "setAlias", "file:" + UI + "src/sub/n1.sql", "Alias nested");
				pump(2500);
			}
			state();
			firstLaunch = true;
			Files.writeString(out.resolve("second-launch"), "");
			display.asyncExec(() -> PlatformUI.getWorkbench().close());
			return;
		}
		for (var shell : display.getShells()) { // SQL Ghost Text's one-time welcome
			if (shell.getText().contains("Ghost")) {
				shell.close();
			}
		}
		var explorer = page.showView("org.jkiss.dbeaver.core.projectExplorer");
		page.getWorkbenchWindow().getShell().setBounds(0, 0, 1600, 1000);
		page.setPartState(page.getReference(explorer), IWorkbenchPage.STATE_MAXIMIZED); // drag source and target both visible
		pump(3000);
		log("# second launch");
		state();
		IFolder ui = p.getFolder("Scripts/ui");
		operate(explorer, "F2 rename script", "s0.sql", "F2", "s0r", () -> ui.getFile("src/s0r.sql").exists());
		operate(explorer, "F2 rename folder", "src", "F2", "renamed", () -> ui.getFile("renamed/sub/n0.sql").exists());
		operate(explorer, "drag folder into folder", "sub", "drag", "move", () -> ui.getFile("move/sub/n0.sql").exists());
		operate(explorer, "drag script", "m0.sql", "drag", "renamed", () -> ui.getFile("renamed/m0.sql").exists());
		operate(explorer, "Delete script", "d0.sql", "Delete", null, () -> !ui.getFile("del/d0.sql").exists());
		operate(explorer, "Delete folder (nested)", "move", "Delete", null, () -> !ui.getFolder("move").exists());
		// every remaining editor still loads, and holds the text of the file it names
		List<String> opened = new ArrayList<>();
		for (IEditorReference r : page.getEditorReferences()) {
			var part = r.getEditor(true);
			pump(500);
			var te = part instanceof org.eclipse.ui.texteditor.ITextEditor t ? t
					: part.getAdapter(org.eclipse.ui.texteditor.ITextEditor.class);
			String first = te.getDocumentProvider().getDocument(te.getEditorInput()).get().lines().findFirst().orElse("");
			opened.add(((IFileEditorInput) te.getEditorInput()).getFile().getName() + " <" + first + ">");
		}
		log("# activated " + opened);
		state();
	}

	private Object model() throws Exception {
		Class<?> service = org.eclipse.core.runtime.Platform.getBundle("com.abapblog.verticaltabs")
				.loadClass("com.abapblog.verticaltabs.workspace.WorkspaceService");
		return service.getMethod("model").invoke(service.getMethod("get").invoke(null));
	}

	private static Object call(Object target, String method, Object... args) throws Exception {
		for (var m : target.getClass().getMethods()) {
			if (m.getName().equals(method) && m.getParameterCount() == args.length) {
				return m.invoke(target, args);
			}
		}
		throw new NoSuchMethodException(method);
	}

	private static boolean exists(String path) {
		return ResourcesPlugin.getWorkspace().getRoot().getFile(org.eclipse.core.runtime.Path.fromPortableString(path)).exists();
	}

	/** Editors, their connections, and the plug-in's rows and metadata. */
	private void state() throws Exception {
		var source = org.eclipse.core.runtime.Platform.getBundle("org.jkiss.dbeaver.ui.editors.base")
				.loadClass("org.jkiss.dbeaver.ui.editors.EditorUtils").getMethod("getInputDataSource", org.eclipse.ui.IEditorInput.class);
		List<String> missing = new ArrayList<>();
		int loaded = 0;
		int connected = 0;
		for (IEditorReference r : page.getEditorReferences()) {
			if (r.getEditorInput() instanceof IFileEditorInput f) {
				if (!f.getFile().exists()) {
					missing.add(f.getFile().getName());
				}
				connected += source.invoke(null, f) != null ? 1 : 0;
			}
			loaded += r.getPart(false) != null ? 1 : 0;
		}
		log("#   editors " + page.getEditorReferences().length + " (loaded " + loaded + ", connected " + connected + ", missing "
				+ missing + ")");
		var view = page.findView("com.abapblog.verticaltabs.view");
		if (view == null) {
			return;
		}
		var viewer = (org.eclipse.jface.viewers.TreeViewer) view.getClass().getMethod("getTreeViewer").invoke(null);
		viewer.expandAll();
		pump(300);
		List<String> rows = new ArrayList<>();
		rows(viewer.getTree().getItems(), rows);
		Object model = model();
		List<String> meta = new ArrayList<>();
		List<String> orphans = new ArrayList<>();
		for (Object key : (java.util.Set<?>) call(model, "tabKeys")) {
			if (!key.toString().startsWith("file:" + UI)) {
				continue;
			}
			String path = key.toString().substring(5);
			if (!exists(path)) {
				orphans.add(path.substring(UI.length()));
			}
			Object info = call(model, "tab", key);
			String alias = (String) call(info, "alias");
			String container = (String) call(info, "container");
			String tag = ((boolean) call(info, "pinned") ? " pin" : "") + (alias == null ? "" : " '" + alias + "'")
					+ (container.isEmpty() ? "" : " grouped");
			if (!tag.isEmpty()) {
				meta.add(path.substring(UI.length()) + tag);
			}
		}
		log("#   rows " + (rows.size() > 12 ? rows.size() + " rows" : rows));
		log("#   metadata " + meta.stream().sorted().toList() + " entries on missing files " + orphans);
	}

	private static void rows(org.eclipse.swt.widgets.TreeItem[] items, List<String> into) {
		for (var item : items) {
			into.add(item.getText());
			rows(item.getItems(), into);
		}
	}

	/** Many editors that were never loaded, one of them with unsaved text. */
	private void bulk(int n) throws Exception {
		IProject p = ResourcesPlugin.getWorkspace().getRoot().getProject("General");
		IFolder src = folder(p, "bulk/src");
		if (!Files.exists(out.resolve("second-launch"))) {
			for (int i = 0; i < n; i++) {
				IDE.openEditor(page, file(src, "s" + i + ".sql"), "org.jkiss.dbeaver.ui.editors.sql.SQLEditor", true);
				while (display.readAndDispatch()) {
					// keep up
				}
			}
			pump(3000);
			firstLaunch = true;
			Files.writeString(out.resolve("second-launch"), "");
			display.asyncExec(() -> PlatformUI.getWorkbench().close());
			return;
		}
		IFolder moved = p.getFolder("Scripts/bulk/moved");
		state();
		measure("rename folder, 99 unloaded", m -> src.move(moved.getFullPath(), true, m), () -> moved.exists());
		state();
		var part = page.getActiveEditor();
		var te = part instanceof org.eclipse.ui.texteditor.ITextEditor t ? t
				: part.getAdapter(org.eclipse.ui.texteditor.ITextEditor.class);
		var doc = te.getDocumentProvider().getDocument(te.getEditorInput());
		doc.replace(0, 0, "-- unsaved\n");
		pump(1000);
		IFile dirty = ((IFileEditorInput) te.getEditorInput()).getFile();
		measure("delete folder with unsaved text", m -> moved.delete(true, m), () -> !moved.exists());
		pump(3000);
		boolean kept = java.util.Arrays.stream(page.getEditorReferences()).anyMatch(r -> r.getPart(false) == part);
		log("# unsaved editor of " + dirty.getName() + " kept=" + kept + " dirty=" + (kept && part.isDirty()) + " text kept="
				+ doc.get().startsWith("-- unsaved"));
		state();
	}

	private void scenario(int n) throws Exception {
		IProject p = ResourcesPlugin.getWorkspace().getRoot().getProject("General");
		page.closeAllEditors(false);
		pump(1000);
		String root = "lc" + n;
		IFolder open = folder(p, root + "/open");
		IFolder other = folder(p, root + "/other");
		IFolder closed = folder(p, root + "/closed");
		List<IFile> files = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			files.add(file(open, "s" + i + ".sql"));
		}
		file(closed, "c1.sql");
		file(closed, "c2.sql");
		long t0 = System.nanoTime();
		for (IFile f : files) {
			IDE.openEditor(page, f, "org.jkiss.dbeaver.ui.editors.sql.SQLEditor", true);
			while (display.readAndDispatch()) {
				// keep up
			}
		}
		pump(3000);
		log("# n=" + n + " opened " + page.getEditorReferences().length + " editors in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
		String base = "/General/Scripts/" + root;
		String suffix = " n=" + n;

		measure("rename closed script" + suffix, m -> closed.getFile("c1.sql").move(closed.getFile("c1r.sql").getFullPath(), true, m),
				() -> closed.getFile("c1r.sql").exists());
		measure("delete closed script" + suffix, m -> closed.getFile("c2.sql").delete(true, m), () -> !closed.getFile("c2.sql").exists());
		measure("rename open script" + suffix, m -> open.getFile("s0.sql").move(open.getFile("s0r.sql").getFullPath(), true, m),
				() -> editorsUnder(base + "/open/s0r.sql") == 1);
		measure("move open script" + suffix, m -> open.getFile("s1.sql").move(other.getFile("s1.sql").getFullPath(), true, m),
				() -> editorsUnder(base + "/other/s1.sql") == 1);
		measure("delete open script" + suffix, m -> open.getFile("s2.sql").delete(true, m),
				() -> page.getEditorReferences().length == n - 1);
		IFolder renamed = p.getFolder("Scripts").getFolder(root).getFolder("renamed");
		measure("rename folder with open scripts" + suffix, m -> open.move(renamed.getFullPath(), true, m),
				() -> editorsUnder(base + "/renamed/") == n - 2);
		IFolder nested = p.getFolder("Scripts").getFolder(root).getFolder("other").getFolder("nested");
		measure("move folder into folder" + suffix, m -> renamed.move(nested.getFullPath(), true, m),
				() -> editorsUnder(base + "/other/nested/") == n - 2);
		measure("delete folder with open scripts" + suffix, m -> other.delete(true, m), () -> page.getEditorReferences().length == 0);
		log("# n=" + n + " left open: " + page.getEditorReferences().length);
	}
}
