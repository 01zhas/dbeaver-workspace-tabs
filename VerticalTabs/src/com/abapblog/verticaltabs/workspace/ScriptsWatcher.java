package com.abapblog.verticaltabs.workspace;

import org.eclipse.core.resources.IFolder;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.PlatformUI;

/**
 * Eclipse does not see files that change on disk outside DBeaver until the folder is refreshed, so the panel could
 * not follow them. This refreshes the Scripts folder every few seconds while DBeaver is in front and at once when its
 * window is activated; changes then arrive as ordinary workspace events and the panel follows.
 */
public final class ScriptsWatcher {
	private static final long PERIOD_MS = 4000;
	private static final long MAX_PERIOD_MS = 60000;
	/** Next wait: a slow refresh (big or network folder) is repeated less often, so it never keeps the disk busy. */
	private static volatile long period = PERIOD_MS;
	private static volatile boolean running;

	private ScriptsWatcher() {
	}

	public static synchronized void start() {
		if (running) {
			return;
		}
		running = true;
		Job job = new Job("Refresh Scripts folder") {
			@Override
			protected IStatus run(IProgressMonitor monitor) {
				if (!PlatformUI.isWorkbenchRunning() || PlatformUI.getWorkbench().isClosing()) {
					running = false;
					return Status.OK_STATUS;
				}
				Display d = PlatformUI.getWorkbench().getDisplay();
				boolean[] front = { false };
				if (!d.isDisposed()) {
					d.syncExec(() -> front[0] = d.getActiveShell() != null);
				}
				if (front[0]) {
					long t = System.nanoTime();
					refreshNow();
					long ms = (System.nanoTime() - t) / 1_000_000;
					period = Math.min(MAX_PERIOD_MS, Math.max(PERIOD_MS, ms * 10));
				}
				schedule(period);
				return Status.OK_STATUS;
			}
		};
		job.setSystem(true);
		job.schedule(PERIOD_MS);
		if (PlatformUI.isWorkbenchRunning()) {
			Display d = PlatformUI.getWorkbench().getDisplay();
			d.asyncExec(() -> d.addFilter(org.eclipse.swt.SWT.Activate, e -> {
				if (e.widget instanceof org.eclipse.swt.widgets.Shell s && s.getParent() == null) {
					job.schedule(0);
				}
			}));
		}
	}

	/** Refreshes the Scripts folder of the active project from disk (cheap when nothing changed). */
	public static void refreshNow() {
		try {
			IFolder root = DiskSync.scriptsRoot();
			if (root != null && root.exists()) {
				root.refreshLocal(org.eclipse.core.resources.IResource.DEPTH_INFINITE, null);
			}
		} catch (Exception | LinkageError e) {
			// the next round tries again
		}
	}
}
