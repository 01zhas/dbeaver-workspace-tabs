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
	void newScriptWithGeneratedTextMovesToo() {
		assertEquals(ROOT + "/Sales", NewScriptFiler.targetDir(ROOT, ROOT + "/pg-main/Script.sql", 12, "Sales", true));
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

	@Test
	void withoutChosenProjectTheOneWithOpenScriptsIsActive() {
		WorkspaceModel m = new WorkspaceModel();
		assertNull(NewScript.busiestProject(m));
		String a = m.createFolder(WorkspaceModel.ROOT, "Sales");
		String b = m.createFolder(WorkspaceModel.ROOT, "Marketing");
		m.ensureTab("file:/p/x");
		m.ensureTab("file:/p/y");
		m.ensureTab("file:/p/z");
		m.move(java.util.List.of(WorkspaceModel.Item.tab("file:/p/x")), a, -1);
		m.move(java.util.List.of(WorkspaceModel.Item.tab("file:/p/y")), b, -1);
		m.move(java.util.List.of(WorkspaceModel.Item.tab("file:/p/z")), b, -1);
		assertEquals(b, NewScript.busiestProject(m));
		m.setClosed("file:/p/y", true);
		m.setClosed("file:/p/z", true);
		assertEquals(a, NewScript.busiestProject(m));
	}
}
