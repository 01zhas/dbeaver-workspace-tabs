package com.abapblog.verticaltabs.workspace;

import org.eclipse.swt.widgets.Display;

/**
 * Tells the view to repaint when DBeaver's connections or their colors change, or the theme
 * switches. Registered once; every listener is removed on {@link #stop()}. Optional: without DBeaver
 * it does nothing.
 */
public final class ConnectionColorEvents {
	private static Object handle;

	private ConnectionColorEvents() {
	}

	public static synchronized void start(Runnable repaint) {
		stop();
		try {
			handle = new Impl(repaint);
		} catch (LinkageError | RuntimeException e) {
			handle = null; // no DBeaver: nothing to follow
		}
	}

	public static synchronized void stop() {
		if (handle instanceof Impl i) {
			i.close();
		}
		handle = null;
	}

	private static final class Impl implements org.jkiss.dbeaver.model.DBPEventListener {
		private final Runnable repaint;
		private final java.util.List<org.jkiss.dbeaver.model.app.DBPDataSourceRegistry> registries = new java.util.ArrayList<>();
		private final org.eclipse.jface.util.IPropertyChangeListener themeListener;

		Impl(Runnable repaint) {
			this.repaint = repaint;
			for (var project : org.jkiss.dbeaver.runtime.DBWorkbench.getPlatform().getWorkspace().getProjects()) {
				var registry = project.getDataSourceRegistry();
				if (registry != null) {
					registry.addDataSourceListener(this);
					registries.add(registry);
				}
			}
			themeListener = e -> {
				ConnectionColors.reset();
				post();
			};
			org.eclipse.ui.PlatformUI.getWorkbench().getThemeManager().addPropertyChangeListener(themeListener);
		}

		@Override
		public void handleDataSourceEvent(org.jkiss.dbeaver.model.DBPEvent event) {
			if (event.getAction() == org.jkiss.dbeaver.model.DBPEvent.Action.OBJECT_UPDATE
					|| event.getAction() == org.jkiss.dbeaver.model.DBPEvent.Action.OBJECT_ADD
					|| event.getAction() == org.jkiss.dbeaver.model.DBPEvent.Action.OBJECT_REMOVE) {
				post();
			}
		}

		private void post() {
			Display d = Display.getDefault();
			if (!d.isDisposed()) {
				d.asyncExec(repaint);
			}
		}

		void close() {
			registries.forEach(r -> r.removeDataSourceListener(this));
			registries.clear();
			try {
				org.eclipse.ui.PlatformUI.getWorkbench().getThemeManager().removePropertyChangeListener(themeListener);
			} catch (RuntimeException e) {
				// workbench is shutting down
			}
		}
	}
}
