package com.abapblog.verticaltabs.workspace;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.util.List;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.jface.layout.GridLayoutFactory;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.jface.resource.LocalResourceManager;
import org.eclipse.jface.preference.IPreferenceStore;
import org.eclipse.jface.text.IDocument;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CLabel;
import org.eclipse.swt.custom.StyleRange;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IFileEditorInput;
import org.eclipse.ui.PlatformUI;

import com.abapblog.verticaltabs.Activator;
import com.abapblog.verticaltabs.preferences.PreferenceConstants;
import com.abapblog.verticaltabs.tree.nodes.TabNode;

/**
 * Hover preview of a script's SQL. Reads the live editor document (so unsaved
 * text is shown) or, for an editor that is not instantiated yet, the first
 * bytes of the file in a background job. It never activates or loads an editor,
 * never runs SQL, never opens a connection.
 */
public final class SqlPreview {
	private static final int MAX_CHARS = 2_000;
	private static SqlPreview instance;

	private final Tree tree;
	private final IPreferenceStore prefs = Activator.getDefault().getPreferenceStore();
	private Shell popup;
	private LocalResourceManager resources;
	private TabNode shownFor;
	private TabNode pending; // the row the pointer rests on
	private int token;

	public static void install(Tree tree) {
		instance = new SqlPreview(tree);
	}

	public static void hide() {
		if (instance != null) {
			instance.close();
		}
	}

	private SqlPreview(Tree tree) {
		this.tree = tree;
		tree.addListener(SWT.MouseMove, e -> onMove(e.x, e.y));
		tree.addListener(SWT.MouseExit, e -> {
			if (!pointerInsidePopup()) {
				cancelPending();
				close();
			}
		});
		tree.addListener(SWT.MouseDown, e -> close());
		tree.addListener(SWT.KeyDown, e -> {
			if (e.keyCode == SWT.ESC) {
				cancelPending();
				close();
			}
		});
		tree.addListener(SWT.MouseWheel, e -> {
			cancelPending();
			close();
		});
		tree.getVerticalBar().addListener(SWT.Selection, e -> {
			cancelPending();
			close();
		});
		tree.addListener(SWT.FocusOut, e -> {
			if (!pointerInsidePopup()) {
				cancelPending();
				close();
			}
		});
		Listener deactivate = e -> {
			cancelPending();
			close();
		};
		Shell shell = tree.getShell();
		shell.addListener(SWT.Deactivate, deactivate);
		tree.addListener(SWT.Dispose, e -> {
			close();
			if (!shell.isDisposed()) {
				shell.removeListener(SWT.Deactivate, deactivate);
			}
		});
	}

	private void cancelPending() {
		token++;
		pending = null;
	}

	private void onMove(int x, int y) {
		if (!prefs.getBoolean(PreferenceConstants.HOVER_ENABLED)) {
			return;
		}
		TreeItem item = tree.getItem(new Point(x, y));
		TabNode node = item != null && item.getData() instanceof TabNode t ? t : null;
		if (node == pending) {
			return; // still on the same row
		}
		boolean wasShowing = popup != null && !popup.isDisposed();
		cancelPending();
		if (node == null) {
			close();
			return;
		}
		pending = node;
		int mine = token;
		// moving between neighbouring rows while a preview is up: keep it (no flicker) and switch after a short pause
		int delay = wasShowing ? SWITCH_DELAY_MS : Math.max(0, prefs.getInt(PreferenceConstants.HOVER_DELAY_MS));
		Display.getDefault().timerExec(delay, () -> {
			if (mine == token && !tree.isDisposed() && pending == node) {
				show(node, item);
			}
		});
	}

	private boolean pointerInsidePopup() {
		return popup != null && !popup.isDisposed()
				&& popup.getBounds().contains(Display.getDefault().getCursorLocation());
	}

	private void show(TabNode node, TreeItem item) {
		if (item.isDisposed()) {
			return;
		}
		int maxLines = Math.max(1, prefs.getInt(PreferenceConstants.HOVER_LINES));
		WorkspaceService ws = WorkspaceService.get();
		ws.flushText();
		IDocument doc = ws.documentFor(node.getKey());
		if (doc != null) {
			String first = WorkspaceService.firstLines(doc, maxLines, MAX_CHARS);
			render(node, item, first, doc.getNumberOfLines() > maxLines, Math.max(0, doc.getNumberOfLines() - maxLines));
			return;
		}
		IFile file = fileOf(node);
		if (file == null) {
			render(node, item, "(This editor has not been loaded yet.)", false, 0);
			return;
		}
		int mine = token;
		Job job = new Job("Read script preview") {
			@Override
			protected IStatus run(IProgressMonitor monitor) {
				StringBuilder b = new StringBuilder();
				int lines = 0;
				boolean more = false;
				try (InputStream in = file.getContents(); Reader r = new InputStreamReader(in, file.getCharset())) {
					int c;
					while ((c = r.read()) >= 0 && b.length() < MAX_CHARS) {
						if (c == '\n' && ++lines >= maxLines) {
							more = true;
							break;
						}
						b.append((char) c);
					}
				} catch (Exception e) {
					b.setLength(0);
					b.append("(Script could not be read.)");
				}
				String text = b.toString();
				boolean truncated = more;
				Display.getDefault().asyncExec(() -> {
					if (mine == token && pending == node && !tree.isDisposed() && !item.isDisposed()) {
						render(node, item, text, truncated, 0);
					}
				});
				return Status.OK_STATUS;
			}
		};
		job.setSystem(true);
		job.schedule();
	}

	private static IFile fileOf(TabNode node) {
		try {
			IEditorInput in = node.getEditorReference().getEditorInput();
			return in instanceof IFileEditorInput f && f.getFile().isAccessible() ? f.getFile() : null;
		} catch (Exception e) {
			return null;
		}
	}

	private static final int MAX_WIDTH = 440;
	private static final int MIN_WIDTH = 240;
	private static final int MAX_HEIGHT = 200;
	private static final int GAP = 6;
	private static final int SWITCH_DELAY_MS = 140;

	private void render(TabNode node, TreeItem item, String text, boolean truncated, int hiddenLines) {
		long t0 = System.nanoTime();
		close();
		Shell parent = tree.getShell();
		popup = new Shell(parent, SWT.TOOL | SWT.ON_TOP | SWT.NO_FOCUS);
		resources = new LocalResourceManager(JFaceResources.getResources(), popup);
		Display d = popup.getDisplay();
		Color bg = themeColor("org.jkiss.dbeaver.sql.editor.color.text.background", d.getSystemColor(SWT.COLOR_LIST_BACKGROUND));
		Color fg = themeColor("org.jkiss.dbeaver.sql.editor.color.text.foreground", d.getSystemColor(SWT.COLOR_LIST_FOREGROUND));
		boolean dark = isDark(bg.getRGB());
		Color border = d.getSystemColor(SWT.COLOR_WIDGET_NORMAL_SHADOW);
		popup.setBackground(border); // 1 px frame
		GridLayoutFactory.fillDefaults().margins(1, 1).spacing(0, 0).applyTo(popup);
		Composite body = new Composite(popup, SWT.NONE);
		body.setBackground(bg);
		GridLayoutFactory.fillDefaults().margins(6, 4).spacing(0, 3).applyTo(body);
		GridDataFactory.fillDefaults().grab(true, true).applyTo(body);

		String conn = "";
		try {
			conn = DbeaverBridge.connectionName(node.getEditorReference().getEditorInput());
		} catch (Exception e) {
			// no input
		}
		String title = node.getTitle().startsWith("*") ? node.getTitle().substring(1) : node.getTitle();
		title = title.replaceFirst("^<[^>]*>\\s", "");
		CLabel header = new CLabel(body, SWT.NONE);
		header.setText(title + (conn.isEmpty() || conn.startsWith("<") ? "" : "  \u00b7  " + conn)
				+ (node.isDirtyEditor() ? "  \u00b7  unsaved" : ""));
		header.setBackground(bg);
		header.setForeground(d.getSystemColor(SWT.COLOR_WIDGET_NORMAL_SHADOW));
		header.setMargins(0, 0, 0, 0);
		GridDataFactory.fillDefaults().grab(true, false).applyTo(header);

		StyledText st = new StyledText(body, SWT.READ_ONLY | SWT.MULTI | SWT.WRAP);
		st.setFont(JFaceResources.getTextFont());
		st.setBackground(bg);
		st.setForeground(fg);
		st.setTabs(4);
		st.setCaret(null);
		st.setMargins(0, 0, 0, 0);
		st.setText(text);
		st.setStyleRanges(styles(text, dark));
		if (truncated) {
			int start = st.getCharCount();
			String more = (text.endsWith("\n") ? "" : "\n") + (hiddenLines > 0 ? "\u2026 " + hiddenLines + " more line" + (hiddenLines == 1 ? "" : "s") : "\u2026");
			st.append(more);
			StyleRange sr = new StyleRange(start, more.length(), d.getSystemColor(SWT.COLOR_WIDGET_NORMAL_SHADOW), null);
			sr.fontStyle = SWT.ITALIC;
			st.setStyleRange(sr);
		}
		// size to the content: narrow for short SQL, capped for long SQL; wrapped lines count, nothing scrolls
		int width = MIN_WIDTH;
		GC gc = new GC(st);
		try {
			gc.setFont(st.getFont());
			for (String line : st.getText().split("\n", -1)) {
				width = Math.max(width, gc.textExtent(line.replace("\t", "    ")).x + 14);
			}
		} finally {
			gc.dispose();
		}
		width = Math.min(width, MAX_WIDTH);
		int headerHeight = header.computeSize(SWT.DEFAULT, SWT.DEFAULT).y;
		Point want = st.computeSize(width - 14, SWT.DEFAULT);
		int height = Math.min(want.y, MAX_HEIGHT - headerHeight - 12);
		GridDataFactory.fillDefaults().grab(true, true).hint(width - 14, height).applyTo(st);
		popup.addListener(SWT.MouseExit, e -> {
			if (!popup.getBounds().contains(Display.getDefault().getCursorLocation())) {
				close();
			}
		});
		body.addListener(SWT.MouseDown, e -> close());
		header.addListener(SWT.MouseDown, e -> close());
		st.addListener(SWT.MouseDown, e -> close());
		popup.pack();
		position(item);
		shownFor = node;
		popup.setVisible(true); // never open(): that could take focus away from the user's editor
		Metrics.record("hoverRender", System.nanoTime() - t0);
	}

	private static Color themeColor(String key, Color fallback) {
		try {
			Color c = PlatformUI.getWorkbench().getThemeManager().getCurrentTheme().getColorRegistry().get(key);
			return c != null ? c : fallback;
		} catch (RuntimeException e) {
			return fallback;
		}
	}

	/** Prefer the side of the list with room (outside it), aligned with the row; always inside the monitor. */
	private void position(TreeItem item) {
		Rectangle ib = item.getBounds();
		Rectangle screen = tree.getMonitor().getClientArea();
		Point size = popup.getSize();
		Rectangle t = tree.getDisplay().map(tree, null, tree.getClientArea());
		Point rowTop = tree.toDisplay(0, ib.y);
		int x;
		if (t.x + t.width + GAP + size.x <= screen.x + screen.width) {
			x = t.x + t.width + GAP; // right of the list
		} else if (t.x - GAP - size.x >= screen.x) {
			x = t.x - GAP - size.x; // left of the list
		} else { // no room beside the list (wide bottom panel): just below the pointer's row, over empty row space
			x = Math.min(Math.max(screen.x, t.x + Math.min(ib.x + ib.width, t.width / 2)), screen.x + screen.width - size.x);
		}
		int y = rowTop.y;
		if (x < t.x + t.width && x + size.x > t.x) { // overlapping the list: go below the row, or above if no room
			y = rowTop.y + ib.height + 2;
			if (y + size.y > screen.y + screen.height) {
				y = rowTop.y - size.y - 2;
			}
		}
		y = Math.max(screen.y, Math.min(y, screen.y + screen.height - size.y));
		popup.setLocation(x, y);
	}

	private StyleRange[] styles(String text, boolean dark) {
		List<SqlTokens.Span> spans = SqlTokens.scan(text);
		StyleRange[] r = new StyleRange[spans.size()];
		for (int i = 0; i < r.length; i++) {
			SqlTokens.Span s = spans.get(i);
			StyleRange sr = new StyleRange();
			sr.start = s.start();
			sr.length = s.end() - s.start();
			switch (s.kind()) {
			case KEYWORD -> {
				sr.foreground = themed("keyword", dark ? new RGB(110, 170, 255) : new RGB(0, 70, 190));
				sr.fontStyle = SWT.BOLD;
			}
			case STRING -> sr.foreground = themed("string", dark ? new RGB(150, 210, 120) : new RGB(30, 120, 30));
			case COMMENT -> {
				sr.foreground = themed("comment", dark ? new RGB(140, 140, 140) : new RGB(110, 110, 110));
				sr.fontStyle = SWT.ITALIC;
			}
			case NUMBER -> sr.foreground = themed("number", dark ? new RGB(240, 170, 90) : new RGB(170, 90, 0));
			}
			r[i] = sr;
		}
		return r;
	}

	/** The user's SQL editor theme color for a token kind, so the preview matches the editor. */
	private Color themed(String kind, RGB fallback) {
		Color c = themeColor("org.jkiss.dbeaver.sql.editor.color." + kind + ".foreground", null);
		return c != null ? c : color(fallback);
	}

	private Color color(RGB rgb) {
		return resources.create(org.eclipse.jface.resource.ColorDescriptor.createFrom(rgb));
	}

	static boolean isDark(RGB c) {
		return (0.299 * c.red + 0.587 * c.green + 0.114 * c.blue) < 128;
	}

	private void close() {
		if (popup != null && !popup.isDisposed()) {
			popup.dispose();
		}
		popup = null;
		shownFor = null;
	}

	/** For automated tests. */
	public static Rectangle bounds() {
		return instance != null && instance.popup != null && !instance.popup.isDisposed() ? instance.popup.getBounds() : new Rectangle(0, 0, 0, 0);
	}

	/** For automated tests. */
	public static boolean isShowing() {
		return instance != null && instance.popup != null && !instance.popup.isDisposed();
	}
}
