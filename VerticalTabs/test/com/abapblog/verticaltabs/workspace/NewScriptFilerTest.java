package com.abapblog.verticaltabs.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class NewScriptFilerTest {
	private static final String ROOT = "/General/Scripts";

	@Test
	void newEmptyScriptInConnectionFolderMovesToActiveProject() {
		assertEquals(ROOT + "/Sales", NewScriptFiler.targetDir(ROOT, ROOT + "/pg-main/Script.sql", 0, "Sales", true));
		assertEquals(ROOT + "/Sales", NewScriptFiler.targetDir(ROOT, ROOT + "/Script.sql", 0, "Sales", true));
	}

	@Test
	void scriptWithTextIsNeverMoved() {
		assertNull(NewScriptFiler.targetDir(ROOT, ROOT + "/pg-main/Script.sql", 12, "Sales", true));
	}

	@Test
	void alreadyInActiveProjectStays() {
		assertNull(NewScriptFiler.targetDir(ROOT, ROOT + "/Sales/Script.sql", 0, "Sales", true));
		assertNull(NewScriptFiler.targetDir(ROOT, ROOT + "/Sales/q1/Script.sql", 0, "Sales", true));
	}

	@Test
	void noActiveProjectOrDisabledLeavesScript() {
		assertNull(NewScriptFiler.targetDir(ROOT, ROOT + "/pg/S.sql", 0, null, true));
		assertNull(NewScriptFiler.targetDir(ROOT, ROOT + "/pg/S.sql", 0, "Sales", false));
	}

	@Test
	void outsideScriptsIsIgnored() {
		assertNull(NewScriptFiler.targetDir(ROOT, "/Other/pg/S.sql", 0, "Sales", true));
		assertNull(NewScriptFiler.targetDir(ROOT, "/General/ScriptsX/S.sql", 0, "Sales", true));
	}

	@Test
	void folderNamesAreSafeOnWindows() {
		assertEquals("_con", DiskSync.diskName("con"));
		assertEquals("_nul.txt", DiskSync.diskName("nul.txt"));
		assertEquals("Reports", DiskSync.diskName("Reports. "));
		assertEquals("a_b", DiskSync.diskName("a:b"));
		assertEquals("_", DiskSync.diskName(".."));
		assertEquals("Отчёты 2026", DiskSync.diskName("Отчёты 2026"));
		assertEquals("console", DiskSync.diskName("console"));
	}
}
