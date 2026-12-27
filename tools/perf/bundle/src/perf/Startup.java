package perf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MPartSashContainer;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IStartup;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.ide.IDE;

/**
 * Measures how long the UI thread is busy for common layout actions in a real DBeaver workbench.
 * Each action is run on the UI thread and followed by a drain of the event queue (layout and paint), the time is wall clock.
 * Output: $PERF_OUT/perf-result.txt (only timings and the platform name). Starts only when $PERF_OUT is set.
 */
public class Startup implements IStartup {
    @Override
    public void earlyStartup() {
        String out = System.getenv("PERF_OUT");
        if (out == null) return;
        Display display = Display.getDefault();
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(Long.getLong("perf.settle", 45_000));
            } catch (InterruptedException e) { return; }
            display.asyncExec(() -> new Run(display, Path.of(out)).go());
        }, "perf-start");
        t.setDaemon(true);
        t.start();
    }

    private static final class Run {
        private final Display display;
        private final Path out;
        private final StringBuilder log = new StringBuilder();

        Run(Display display, Path out) { this.display = display; this.out = out; }

        void go() {
            line("platform " + System.getProperty("os.name") + " java " + System.getProperty("java.version") + " cpus " + Runtime.getRuntime().availableProcessors());
            try {
                resize();
                tabs();
                scroll();
            } catch (Throwable t) {
                line("ERROR " + t);
            }
            try {
                Files.writeString(out.resolve("perf-result.txt"), log.toString());
                Files.writeString(out.resolve("perf.done"), "done");
            } catch (IOException ignored) { }
            if (System.getenv("PERF_EXIT") != null) PlatformUI.getWorkbench().close();
        }

        private void line(String s) { log.append(s).append('\n'); }

        private long timed(Runnable r) {
            long t0 = System.nanoTime();
            r.run();
            for (int i = 0; i < 200 && display.readAndDispatch(); i++) { /* drain layout and paint */ }
            return (System.nanoTime() - t0) / 1_000_000;
        }

        private void report(String name, List<Long> ms) {
            Collections.sort(ms);
            long sum = 0;
            for (long v : ms) sum += v;
            line(String.format("%-28s n=%d median=%d ms p95=%d ms max=%d ms total=%d ms", name, ms.size(), ms.get(ms.size() / 2),
                ms.get((int) (ms.size() * 0.95)), ms.get(ms.size() - 1), sum));
        }

        private void resize() {
            MApplication app = PlatformUI.getWorkbench().getService(MApplication.class);
            EModelService ms = PlatformUI.getWorkbench().getService(EModelService.class);
            List<MPartSashContainer> sashes = ms.findElements(app, null, MPartSashContainer.class);
            List<Long> times = new ArrayList<>();
            int used = 0;
            for (MPartSashContainer c : sashes) {
                if (!c.isVisible() || c.getChildren().size() < 2 || !(c.getWidget() instanceof Composite comp) || comp.isDisposed()) continue;
                used++;
                MUIElement first = c.getChildren().get(0);
                String original = first.getContainerData();
                for (int i = 0; i < 20; i++) {
                    String w = (i % 2 == 0) ? "2000" : "5000";
                    times.add(timed(() -> { first.setContainerData(w); comp.layout(true, true); }));
                }
                first.setContainerData(original);
                comp.layout(true, true);
            }
            line("pane containers resized: " + used);
            if (!times.isEmpty()) report("resize panes", times);
        }

        private void tabs() throws Exception {
            IWorkbenchPage page = PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
            IProject project = null;
            for (IProject p : ResourcesPlugin.getWorkspace().getRoot().getProjects()) if (p.isOpen()) { project = p; break; }
            List<IEditorPart> editors = new ArrayList<>();
            if (project != null) {
                IFile[] files = findScripts(project);
                for (int i = 0; i < Math.min(files.length, 8); i++) editors.add(IDE.openEditor(page, files[i]));
            }
            for (int i = 0; i < 10 && display.readAndDispatch(); i++) { }
            if (editors.size() < 2) { line("tabs: not enough editors (" + editors.size() + ")"); return; }
            List<Long> cold = new ArrayList<>(), warm = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                IEditorPart e = editors.get(i % editors.size());
                (i < editors.size() ? cold : warm).add(timed(() -> page.activate(e)));
            }
            report("tabs, first visit (" + editors.size() + ")", cold);
            report("tabs, repeated switches", warm);
        }

        private IFile[] findScripts(IProject project) throws Exception {
            List<IFile> files = new ArrayList<>();
            project.accept(r -> {
                if (r instanceof IFile f && "sql".equalsIgnoreCase(f.getFileExtension())) files.add(f);
                return true;
            });
            files.sort((a, b) -> a.getName().compareTo(b.getName()));
            return files.toArray(new IFile[0]);
        }

        private void scroll() {
            IWorkbenchPage page = PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
            IEditorPart ed = null;
            try {
                for (IProject p : ResourcesPlugin.getWorkspace().getRoot().getProjects()) {
                    for (IFile f : findScripts(p)) if (f.getName().equals("big.sql")) ed = IDE.openEditor(page, f);
                }
            } catch (Exception e) { line("scroll: " + e); }
            if (ed == null) ed = page.getActiveEditor();
            for (int i = 0; i < 20 && display.readAndDispatch(); i++) { }
            StyledText st = ed == null ? null : findStyled((Control) ed.getAdapter(Control.class));
            if (st == null) { line("scroll: no text widget"); return; }
            int lines = st.getLineCount();
            List<Long> times = new ArrayList<>();
            for (int top = 0; top < lines - 60; top += 40) {
                int t = top;
                times.add(timed(() -> st.setTopIndex(t)));
            }
            report("scroll editor (" + lines + " lines)", times);
        }

        private StyledText findStyled(Control c) {
            if (c instanceof StyledText s) return s;
            if (c instanceof Composite comp) for (Control ch : comp.getChildren()) { StyledText s = findStyled(ch); if (s != null) return s; }
            return null;
        }
    }
}
