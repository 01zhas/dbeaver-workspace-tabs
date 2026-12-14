package com.abapblog.verticaltabs.workspace;

/** Text of a bug report: which plug-in, its version, DBeaver version and platform. Nothing else, nothing sensitive. */
public final class IssueReport {
	private IssueReport() {
	}

	public static String text(String plugin, String pluginVersion, String dbeaver, String platform) {
		return "Plugin: " + plugin + " " + pluginVersion + "\nDBeaver: " + dbeaver + "\nPlatform: " + platform
				+ "\n\nWhat happened:\n";
	}
}
