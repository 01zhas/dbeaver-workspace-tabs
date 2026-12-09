package com.abapblog.verticaltabs.workspace;

import java.util.HashMap;
import java.util.Map;

import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IEditorInput;

/**
 * Row colors for a script, taken from DBeaver itself so a vertical tab looks like the editor's
 * horizontal tab: the connection's own color, else its connection type color
 * ({@code UIUtils.getConnectionColor}), blended with the editor tab fill with the same
 * {@code UIStyles} helpers and factors as DBeaver's {@code DBeaverCTabFolderRenderer}.
 * Nothing here connects to a database or invents a palette; without DBeaver, or without a
 * configured color, {@link #of} returns null and the native row appearance is used.
 */
public final class ConnectionColors {
	/** Fill, hover fill and outline of a tab. Owned by the cache; never dispose. */
	public record Palette(Color fill, Color hot, Color outline, Color selected) {
	}

	private static final Map<String, Palette> CACHE = new HashMap<>();

	private ConnectionColors() {
	}

	/** Palette for an editor input, or null when DBeaver has no color for its connection. */
	public static Palette of(IEditorInput input, Color baseTabFill) {
		try {
			return Impl.of(input, baseTabFill);
		} catch (LinkageError | RuntimeException e) {
			lastError = e;
			return null;
		}
	}

	private static volatile Throwable lastError;

	/** Why the last lookup produced no palette because of a failure (for diagnostics and tests). */
	public static Throwable lastError() {
		return lastError;
	}

	/** Drops derived colors (theme change). Must run on the UI thread, after repaint is scheduled. */
	public static void reset() {
		Display d = Display.getCurrent();
		Map<String, Palette> old = new HashMap<>(CACHE);
		CACHE.clear();
		if (d != null) {
			d.asyncExec(() -> old.values().forEach(ConnectionColors::dispose));
		}
	}

	private static void dispose(Palette p) {
		for (Color c : new Color[] { p.fill(), p.hot(), p.outline() }) {
			if (c != null && !c.isDisposed()) {
				c.dispose();
			}
		}
	}

	private static final class Impl {
		static Palette of(IEditorInput input, Color base) {
			var container = org.jkiss.dbeaver.ui.editors.EditorUtils.getInputDataSource(input);
			if (container == null || container.getConnectionConfiguration() == null) {
				return null;
			}
			Color conn = org.jkiss.dbeaver.ui.UIUtils.getConnectionColor(container.getConnectionConfiguration());
			if (conn == null || base == null) {
				return null;
			}
			boolean dark = org.jkiss.dbeaver.ui.UIStyles.isDarkTheme();
			String key = conn.getRGB() + "|" + base.getRGB() + "|" + dark;
			Palette p = CACHE.get(key);
			if (p == null) {
				if (CACHE.size() > 64) {
					reset();
				}
				// same arithmetic as DBeaverCTabFolderRenderer.draw
				Color outline = dark ? org.jkiss.dbeaver.ui.UIStyles.lighten(conn, 0.2f)
						: org.jkiss.dbeaver.ui.UIStyles.darken(conn, 0.2f);
				Color fill = org.jkiss.dbeaver.ui.UIStyles.mix(outline, base, dark ? 0.3f : 0.2f);
				Color hot = dark ? org.jkiss.dbeaver.ui.UIStyles.darken(fill, 0.05f)
						: org.jkiss.dbeaver.ui.UIStyles.lighten(fill, 0.05f);
				p = new Palette(fill, hot, outline, conn); // the selected tab is painted with the raw connection color
				CACHE.put(key, p);
			}
			return p;
		}
	}
}
