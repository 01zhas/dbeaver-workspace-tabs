package com.abapblog.verticaltabs.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class RenameServiceTest {
	@Test
	void keepsTheOldExtensionUnlessAnExtensionWasTyped() {
		assertEquals("y.sql", RenameService.targetFileName("x.sql", "y"));
		assertEquals("y.txt", RenameService.targetFileName("x.sql", "y.txt"));
		assertEquals("Report v1.2.sql", RenameService.targetFileName("x.sql", "Report v1.2"));
		assertEquals("v1.2 final.sql", RenameService.targetFileName("x.sql", "v1.2 final"));
		assertEquals("my.report.sql", RenameService.targetFileName("x.sql", "my.report"));
	}
}
