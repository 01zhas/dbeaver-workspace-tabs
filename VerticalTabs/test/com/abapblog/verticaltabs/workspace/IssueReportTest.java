package com.abapblog.verticaltabs.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class IssueReportTest {
	@Test
	void reportHasOnlyPluginVersionsAndPlatform() {
		assertEquals("Plugin: Workspace Tabs 1.0\nDBeaver: 26.2\nPlatform: Linux amd64\n\nWhat happened:\n",
				IssueReport.text("Workspace Tabs", "1.0", "26.2", "Linux amd64"));
	}
}
