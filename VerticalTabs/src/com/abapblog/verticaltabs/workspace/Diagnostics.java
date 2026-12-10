package com.abapblog.verticaltabs.workspace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.IExecutionListener;
import org.eclipse.core.commands.NotHandledException;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IResourceChangeEvent;
import org.eclipse.core.resources.IResourceDelta;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.Adapters;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.Platform;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.ui.IEditorReference;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.commands.ICommandService;

import com.abapblog.verticaltabs.Activator;

/**
 * Field diagnostics for a freeze that cannot be reproduced. Present in every build, active only in a diagnostic build
 * (the bundle contains {@code diagnostics.on}). It records timings, UI-thread stacks while the UI does not answer,
 * commands, tree clicks and file changes. Names are never written: each path segment or label is a short hash, so the
 * log shows whether two entries are the same thing without saying what they are. Nothing is sent anywhere.
 */
final class Diagnostics {
	private static final long STALL_MS = 1000;
	private static final long LIMIT = 4 * 1024 * 1024;

	private final Path file;
	private final Display display;
	private final AtomicLong asked = new AtomicLong();
	private volatile boolean running = true;
	private volatile Thread ui;

	static void startIfEnabled(Path stateDir) {
		if (Activator.getDefault().getBundle().getEntry("diagnostics.on") != null) {
			new Diagnostics(stateDir.resolve("diagnostics.log")).start();
		}
	}

	private Diagnostics(Path file) {
		this.file = file;
		this.display = PlatformUI.getWorkbench().getDisplay();
	}

	private void start() {
		display.asyncExec(() -> {
			ui = Thread.currentThread();
			environment();
			Listener listener = this::input;
			for (int type : new int[] { SWT.MouseDown, SWT.MouseDoubleClick, SWT.KeyDown, SWT.Selection }) {
				display.addFilter(type, listener);
			}
			commands();
			Thread watchdog = new Thread(this::watch, "workspacetabs-diagnostics");
			watchdog.setDaemon(true);
			watchdog.start();
			display.disposeExec(() -> running = false);
		});
		ResourcesPlugin.getWorkspace().addResourceChangeListener(this::resources, IResourceChangeEvent.POST_CHANGE);
	}

	private synchronized void log(String line) {
		try {
			if (Files.exists(file) && Files.size(file) > LIMIT) {
				return;
			}
			Files.writeString(file, LocalTime.now() + " " + line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
					StandardOpenOption.APPEND);
		} catch (IOException e) {
			// diagnostics must never disturb the product
		}
	}

	private static String hash(String name) {
		return name == null || name.isEmpty() ? "-" : String.format("%06x", name.hashCode() & 0xffffff);
	}

	private static String path(IResource resource) {
		StringBuilder b = new StringBuilder();
		for (String segment : resource.getFullPath().segments()) {
			b.append('/').append(hash(segment));
		}
		return (resource.getType() == IResource.FILE ? "file " : "folder ") + b;
	}

	private void environment() {
		int editors = 0;
		int loaded = 0;
		for (IWorkbenchWindow window : PlatformUI.getWorkbench().getWorkbenchWindows()) {
			for (IWorkbenchPage page : window.getPages()) {
				for (IEditorReference ref : page.getEditorReferences()) {
					editors++;
					loaded += ref.getPart(false) != null ? 1 : 0;
				}
			}
		}
		log("START os=" + System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch")
				+ " dbeaver=" + System.getProperty("eclipse.buildId", "?") + " product="
				+ (Platform.getProduct() == null ? "?" : Platform.getProduct().getDefiningBundle().getVersion()) + " plugin="
				+ Activator.getDefault().getBundle().getVersion() + " sqlghost=" + (Platform.getBundle("dev.sqlghost.dbeaver") != null)
				+ " editors=" + editors + " loaded=" + loaded + " heapMB=" + Runtime.getRuntime().maxMemory() / 1_000_000);
	}

	/** Tree clicks, the keys that rename or delete, and selection changes: where, and on which row. */
	private void input(Event event) {
		if (!(event.widget instanceof Tree tree) || tree.isDisposed()) {
			return;
		}
		if (event.type == SWT.KeyDown && event.keyCode != SWT.DEL && event.keyCode != SWT.BS && event.keyCode != SWT.F2
				&& event.keyCode != SWT.CR) {
			return;
		}
		String type = event.type == SWT.MouseDown ? "mouseDown" : event.type == SWT.MouseDoubleClick ? "doubleClick"
				: event.type == SWT.KeyDown ? "key " + event.keyCode : "selection";
		StringBuilder b = new StringBuilder("TREE ").append(type).append(" view=").append(activePart());
		if (event.type == SWT.MouseDown || event.type == SWT.MouseDoubleClick) {
			b.append(" button=").append(event.button).append(" under=").append(row(tree.getItem(new Point(event.x, event.y))));
		}
		TreeItem[] selected = tree.getSelection();
		b.append(" selected=").append(selected.length).append(selected.length == 0 ? "" : " " + row(selected[0]));
		log(b.toString());
	}

	private static String row(TreeItem item) {
		if (item == null || item.isDisposed()) {
			return "-";
		}
		Object data = item.getData();
		IResource resource = data == null ? null : Adapters.adapt(data, IResource.class);
		String what = resource != null ? path(resource)
				: data == null ? "?" : data.getClass().getSimpleName();
		return "[" + what + " label=" + hash(item.getText()) + " y=" + item.getBounds().y + "]";
	}

	private static String activePart() {
		IWorkbenchWindow window = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
		if (window == null || window.getActivePage() == null || window.getActivePage().getActivePart() == null) {
			return "-";
		}
		return window.getActivePage().getActivePart().getSite().getId();
	}

	private void commands() {
		ICommandService service = PlatformUI.getWorkbench().getService(ICommandService.class);
		service.addExecutionListener(new IExecutionListener() {
			@Override
			public void preExecute(String commandId, ExecutionEvent event) {
				StringBuilder b = new StringBuilder("COMMAND ").append(commandId).append(" view=").append(activePart());
				Object selection = org.eclipse.ui.handlers.HandlerUtil.getCurrentSelection(event);
				if (selection instanceof IStructuredSelection structured) {
					b.append(" targets=").append(structured.size());
					int n = 0;
					for (Object o : structured) {
						IResource resource = Adapters.adapt(o, IResource.class);
						b.append(" [").append(resource != null ? path(resource) : o.getClass().getSimpleName()).append(']');
						if (++n == 5) {
							break;
						}
					}
				}
				log(b.toString());
			}

			@Override
			public void postExecuteSuccess(String commandId, Object returnValue) {
				log("DONE " + commandId);
			}

			@Override
			public void postExecuteFailure(String commandId, org.eclipse.core.commands.ExecutionException exception) {
				Throwable cause = exception.getCause() == null ? exception : exception.getCause();
				log("FAILED " + commandId + " " + cause.getClass().getName());
			}

			@Override
			public void notHandled(String commandId, NotHandledException exception) {
				log("NOTHANDLED " + commandId);
			}
		});
	}

	private void resources(IResourceChangeEvent event) {
		if (event.getDelta() == null) {
			return;
		}
		int[] counts = new int[4]; // added, removed, changed, moved
		StringBuilder first = new StringBuilder();
		try {
			event.getDelta().accept(delta -> {
				IResource resource = delta.getResource();
				int kind = delta.getKind();
				if (resource.getType() == IResource.ROOT || resource.getType() == IResource.PROJECT) {
					return true;
				}
				boolean moved = (delta.getFlags() & (IResourceDelta.MOVED_TO | IResourceDelta.MOVED_FROM)) != 0;
				counts[kind == IResourceDelta.ADDED ? 0 : kind == IResourceDelta.REMOVED ? 1 : 2]++;
				counts[3] += moved ? 1 : 0;
				if (kind != IResourceDelta.CHANGED && first.length() < 300) {
					first.append(kind == IResourceDelta.ADDED ? " +" : " -").append(path(resource));
				}
				return true;
			});
		} catch (CoreException e) {
			return;
		}
		if (counts[0] + counts[1] > 0) {
			log("FILES added=" + counts[0] + " removed=" + counts[1] + " moved=" + counts[3] + first);
		}
	}

	/** Pings the UI thread; while it does not answer, records where it is. */
	private void watch() {
		long reported = 0;
		long nextSample = 0;
		while (running && !display.isDisposed()) {
			long since = asked.get();
			long now = System.currentTimeMillis();
			if (since == 0) {
				if (reported != 0) {
					log("STALL ended after " + (now - reported) + " ms");
					reported = 0;
				}
				asked.set(now);
				try {
					display.asyncExec(() -> asked.set(0));
				} catch (RuntimeException e) {
					return;
				}
			} else if (now - since > STALL_MS && now >= nextSample) {
				reported = since;
				nextSample = now + 5000;
				StringBuilder b = new StringBuilder("STALL " + (now - since) + " ms, UI thread at:");
				StackTraceElement[] stack = ui.getStackTrace();
				for (int i = 0; i < stack.length && i < 40; i++) {
					b.append("\n      ").append(stack[i]);
				}
				log(b.toString());
			}
			try {
				Thread.sleep(200);
			} catch (InterruptedException e) {
				return;
			}
		}
	}
}
