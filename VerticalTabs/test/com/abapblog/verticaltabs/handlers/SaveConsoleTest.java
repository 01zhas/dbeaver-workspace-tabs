package com.abapblog.verticaltabs.handlers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class SaveConsoleTest {
	@Test
	void emptyOrBadNameIsRefused() {
		assertNotNull(SaveConsole.problem(null, "CON"));
		assertNotNull(SaveConsole.problem(null, "aux.sql"));
		assertNull(SaveConsole.problem(null, "console"));
		assertNotNull(SaveConsole.problem(null, ""));
		assertNotNull(SaveConsole.problem(null, "   "));
		assertNotNull(SaveConsole.problem(null, "a:b"));
		assertNull(SaveConsole.problem(null, "Weekly report"));
	}

	@Test
	void sqlExtensionIsAddedOnce() {
		assertEquals("report.sql", SaveConsole.fileName(" report "));
		assertEquals("report.sql", SaveConsole.fileName("report.sql"));
		assertEquals("report.SQL", SaveConsole.fileName("report.SQL"));
	}
}
