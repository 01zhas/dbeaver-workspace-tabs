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
import org.eclipse.swt.custom.StyleRange;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IFileEditorInput;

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
	private static final int MAX_CHARS = 64_000;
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
		tree.addListener(SWT.Dispose, e -> close());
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
		cancelPending();
		close();
		if (node == null) {
			return;
		}
		pending = node;
		int mine = token;
		int delay = Math.max(0, prefs.getInt(PreferenceConstants.HOVER_DELAY_MS));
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
			render(node, item, WorkspaceService.firstLines(doc, maxLines, MAX_CHARS), doc.getNumberOfLines() > maxLines);
			return;
		}
		IFile file = fileOf(node);
		if (file == null) {
			render(node, item, "(This editor has not been loaded yet.)", false);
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
						render(node, item, text, truncated);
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

	private void render(TabNode node, TreeItem item, String text, boolean truncated) {
		long t0 = System.nanoTime();
		close();
		Shell parent = tree.getShell();
		popup = new Shell(parent, SWT.TOOL | SWT.ON_TOP | SWT.NO_FOCUS);
		resources = new LocalResourceManager(JFaceResources.getResources(), popup);
		Display d = popup.getDisplay();
		boolean dark = isDark(d.getSystemColor(SWT.COLOR_LIST_BACKGROUND).getRGB());
		Color bg = d.getSystemColor(SWT.COLOR_LIST_BACKGROUND);
		Color fg = d.getSystemColor(SWT.COLOR_LIST_FOREGROUND);
		popup.setBackground(bg);
		GridLayoutFactory.fillDefaults().margins(6, 6).spacing(0, 4).applyTo(popup);

		Label header = new Label(popup, SWT.NONE);
		String conn = "";
		try {
			conn = DbeaverBridge.connectionName(node.getEditorReference().getEditorInput());
		} catch (Exception e) {
			// no input
		}
		String title = node.getTitle().startsWith("*") ? node.getTitle().substring(1) : node.getTitle();
		header.setText(title + (conn.isEmpty() ? "" : "   •   " + conn)
				+ (node.isDirtyEditor() ? "   •   unsaved changes" : ""));
		header.setBackground(bg);
		header.setForeground(fg);
		header.setFont(JFaceResources.getHeaderFont());
		GridDataFactory.fillDefaults().grab(true, false).applyTo(header);

		StyledText st = new StyledText(popup, SWT.READ_ONLY | SWT.V_SCROLL | SWT.H_SCROLL | SWT.MULTI);
		st.setFont(JFaceResources.getTextFont());
		st.setBackground(bg);
		st.setForeground(fg);
		st.setTabs(4);
		st.setText(truncated ? text + (text.endsWith("\n") ? "" : "\n") + "…" : text);
		st.setStyleRanges(styles(text, dark));
		GridDataFactory.fillDefaults().grab(true, true).hint(560, SWT.DEFAULT).applyTo(st);
		int lineHeight = st.getLineHeight();
		int lines = Math.min(st.getLineCount(), 24);
		((org.eclipse.swt.layout.GridData) st.getLayoutData()).heightHint = Math.max(1, lines) * lineHeight + 8;
		st.addListener(SWT.KeyDown, e -> {
			if (e.keyCode == SWT.ESC) {
				close();
			}
		});
		popup.addListener(SWT.MouseExit, e -> {
			if (!popup.getBounds().contains(Display.getDefault().getCursorLocation())) {
				close();
			}
		});
		st.addListener(SWT.MouseExit, e -> {
			if (!popup.isDisposed() && !popup.getBounds().contains(Display.getDefault().getCursorLocation())) {
				close();
			}
		});
		popup.pack();
		position(item);
		shownFor = node;
		popup.setVisible(true); // never open(): that could take focus away from the user's editor
		Metrics.record("hoverRender", System.nanoTime() - t0);
	}

	private void position(TreeItem item) {
		Rectangle ib = item.getBounds();
		Point p = tree.toDisplay(Math.min(ib.x + ib.width, tree.getBounds().width) + 8, ib.y);
		Rectangle screen = tree.getMonitor().getClientArea();
		Point size = popup.getSize();
		int x = Math.min(p.x, screen.x + screen.width - size.x);
		int y = Math.min(p.y, screen.y + screen.height - size.y);
		popup.setLocation(Math.max(screen.x, x), Math.max(screen.y, y));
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
				sr.foreground = color(dark ? new RGB(110, 170, 255) : new RGB(0, 70, 190));
				sr.fontStyle = SWT.BOLD;
			}
			case STRING -> sr.foreground = color(dark ? new RGB(150, 210, 120) : new RGB(30, 120, 30));
			case COMMENT -> {
				sr.foreground = color(dark ? new RGB(140, 140, 140) : new RGB(110, 110, 110));
				sr.fontStyle = SWT.ITALIC;
			}
			case NUMBER -> sr.foreground = color(dark ? new RGB(240, 170, 90) : new RGB(170, 90, 0));
			}
			r[i] = sr;
		}
		return r;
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
	public static boolean isShowing() {
		return instance != null && instance.popup != null && !instance.popup.isDisposed();
	}
}
