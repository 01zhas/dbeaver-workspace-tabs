package com.abapblog.verticaltabs.handlers;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.runtime.Platform;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.TrayDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.PlatformUI;
import org.osgi.framework.Bundle;

import com.abapblog.verticaltabs.Activator;
import com.abapblog.verticaltabs.workspace.IssueReport;

/**
 * "Report issue": collects versions, environment and an anonymised log excerpt, shows them in an editable box and, on
 * request, opens a prefilled GitHub issue in the browser. Nothing is sent by the plug-in itself.
 */
public class ReportIssue extends AbstractHandler {
	private static final String REPO = "https://github.com/01zhas/dbeaver-workspace-tabs";
	private static final int COPY = IDialogConstants.CLIENT_ID + 1;
	private static final int OPEN = IDialogConstants.CLIENT_ID + 2;

	@Override
	public Object execute(ExecutionEvent event) throws ExecutionException {
		Shell shell = PlatformUI.getWorkbench().getModalDialogShellProvider().getShell();
		new ReportDialog(shell, IssueReport.body(environment(), logExcerpt())).open();
		return null;
	}

	private static List<String[]> environment() {
		List<String[]> rows = new ArrayList<>();
		rows.add(new String[] { "Workspace Tabs", version(Activator.getDefault().getBundle()) });
		rows.add(new String[] { "SQL Ghost Text", version(Platform.getBundle("dev.sqlghost.dbeaver")) });
		rows.add(new String[] { "Data Profiler", version(Platform.getBundle("dev.dataprofiler.dbeaver")) });
		rows.add(new String[] { "DBeaver", Platform.getProduct() == null ? "?"
				: Platform.getProduct().getDefiningBundle().getVersion().toString() });
		rows.add(new String[] { "OS", System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch") });
		rows.add(new String[] { "Java", System.getProperty("java.version") + " (" + System.getProperty("java.vendor") + ")" });
		rows.add(new String[] { "Max heap", Runtime.getRuntime().maxMemory() / 1_000_000 + " MB" });
		rows.add(new String[] { "Locale", System.getProperty("user.language", "?") });
		return rows;
	}

	private static String version(Bundle bundle) {
		return bundle == null ? "not installed" : bundle.getVersion().toString();
	}

	private static String logExcerpt() {
		try {
			Path log = Path.of(Platform.getLogFileLocation().toOSString());
			if (!Files.isRegularFile(log)) {
				return "";
			}
			int max = 512 * 1024;
			byte[] tail;
			try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(log.toFile(), "r")) {
				long size = file.length();
				tail = new byte[(int) Math.min(size, max)];
				file.seek(size - tail.length);
				file.readFully(tail);
			}
			String text = new String(tail, StandardCharsets.UTF_8);
			return IssueReport.logExcerpt(text,
					List.of("com.abapblog.verticaltabs", "dev.sqlghost", "dev.dataprofiler", "workspacetabs"), 5);
		} catch (Exception e) {
			return "";
		}
	}

	private static final class ReportDialog extends TrayDialog {
		private final String initial;
		private Text text;
		private String edited;

		ReportDialog(Shell parent, String initial) {
			super(parent);
			this.initial = initial;
			setShellStyle(getShellStyle() | SWT.RESIZE);
		}

		@Override
		protected void configureShell(Shell shell) {
			super.configureShell(shell);
			shell.setText("Report issue");
		}

		@Override
		protected Control createDialogArea(Composite parent) {
			Composite area = (Composite) super.createDialogArea(parent);
			((GridLayout) area.getLayout()).numColumns = 1;
			Label label = new Label(area, SWT.WRAP);
			label.setText("Review and edit the report. It holds versions, environment and a log excerpt without messages; "
					+ "no SQL, connection names, paths or data. Nothing is sent until you open the issue on GitHub.");
			GridData ld = new GridData(SWT.FILL, SWT.TOP, true, false);
			ld.widthHint = 640;
			label.setLayoutData(ld);
			text = new Text(area, SWT.MULTI | SWT.WRAP | SWT.BORDER | SWT.V_SCROLL);
			text.setText(initial);
			GridData td = new GridData(SWT.FILL, SWT.FILL, true, true);
			td.widthHint = 640;
			td.heightHint = 360;
			text.setLayoutData(td);
			return area;
		}

		@Override
		protected void createButtonsForButtonBar(Composite parent) {
			createButton(parent, COPY, "Copy", false);
			createButton(parent, OPEN, "Open GitHub issue", true);
			createButton(parent, IDialogConstants.CANCEL_ID, IDialogConstants.CLOSE_LABEL, false);
		}

		@Override
		protected void buttonPressed(int id) {
			if (id == COPY || id == OPEN) {
				edited = text.getText();
				copy(edited);
				if (id == OPEN) {
					open(edited);
				}
				return;
			}
			super.buttonPressed(id);
		}

		private void copy(String s) {
			Clipboard clipboard = new Clipboard(getShell().getDisplay());
			try {
				clipboard.setContents(new Object[] { s }, new Transfer[] { TextTransfer.getInstance() });
			} finally {
				clipboard.dispose();
			}
		}

		private void open(String body) {
			try {
				String url = IssueReport.issueUrl(REPO, "[Bug] ", body, 5000);
				PlatformUI.getWorkbench().getBrowserSupport().getExternalBrowser().openURL(URI.create(url).toURL());
			} catch (Exception e) {
				MessageDialog.openInformation(getShell(), "Report issue",
						"Could not open the browser. The report is on the clipboard; paste it into a new issue at " + REPO + "/issues/new");
			}
		}
	}
}
