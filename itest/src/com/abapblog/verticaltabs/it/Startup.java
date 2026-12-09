package com.abapblog.verticaltabs.it;

import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IStartup;

/** Runs the in-workbench integration suite when WORKSPACETABS_ITEST is set. Never active for normal users (not shipped). */
public class Startup implements IStartup {
	@Override
	public void earlyStartup() {
		if (System.getenv("WORKSPACETABS_ITEST") == null) {
			return;
		}
		Display d = Display.getDefault();
		Thread t = new Thread(() -> {
			try {
				Thread.sleep(15000); // let DBeaver finish opening its window and restoring editors
			} catch (InterruptedException e) {
				return;
			}
			d.asyncExec(() -> new Suite().runAll());
		}, "workspacetabs-it");
		t.setDaemon(true);
		t.start();
	}
}
