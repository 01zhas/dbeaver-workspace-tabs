package com.abapblog.verticaltabs.workspace;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.abapblog.verticaltabs.workspace.WorkspaceModel.Item;

class WorkspaceModelTest {
	private final WorkspaceModel m = new WorkspaceModel();

	private static Item t(String k) {
		return Item.tab("file:/p/" + k);
	}

	private void tabs(String... names) {
		for (String n : names) {
			m.ensureTab(t(n).id());
		}
	}

	@Test
	void createNestedFoldersAndCountTabs() {
		String a = m.createFolder(WorkspaceModel.ROOT, "Reports");
		String b = m.createFolder(a, "Monthly");
		tabs("x", "y", "z");
		assertTrue(m.move(List.of(t("x")), a, -1));
		assertTrue(m.move(List.of(t("y"), t("z")), b, -1));
		assertEquals(1, m.countTabs(a, null) - m.countTabs(b, null));
		assertEquals(3, m.countTabs(a, null));
		assertEquals(2, m.countTabs(b, null));
		assertEquals("Reports / Monthly", m.pathString(b));
	}

	@Test
	void emptyFolderIsAllowedAndNamesAreCleaned() {
		String a = m.createFolder(WorkspaceModel.ROOT, "  Sales\u0000\n ");
		assertEquals("Sales", m.folder(a).name());
		assertEquals(0, m.countTabs(a, null));
		assertThrows(IllegalArgumentException.class, () -> m.createFolder(WorkspaceModel.ROOT, "   "));
		assertThrows(IllegalArgumentException.class, () -> m.createFolder("nope", "x"));
		assertFalse(m.renameFolder(a, ""));
		assertTrue(m.renameFolder(a, "S"));
	}

	@Test
	void cannotMoveFolderIntoItselfOrDescendant() {
		String a = m.createFolder(WorkspaceModel.ROOT, "A");
		String b = m.createFolder(a, "B");
		String c = m.createFolder(b, "C");
		assertFalse(m.move(List.of(Item.folder(a)), a, -1));
		assertFalse(m.move(List.of(Item.folder(a)), c, -1));
		assertNotNull(m.moveProblem(List.of(Item.folder(a)), b));
		assertEquals(WorkspaceModel.ROOT, m.folder(a).parent());
		assertTrue(m.move(List.of(Item.folder(c)), WorkspaceModel.ROOT, 0));
		assertEquals(Item.folder(c), m.childrenOf(WorkspaceModel.ROOT).get(0));
	}

	@Test
	void invalidMoveChangesNothing() {
		tabs("x");
		long rev = m.revision();
		assertFalse(m.move(List.of(t("x")), "missing", 0));
		assertFalse(m.move(List.of(), WorkspaceModel.ROOT, 0));
		assertFalse(m.move(List.of(Item.folder("ghost")), WorkspaceModel.ROOT, 0));
		assertEquals(rev, m.revision());
		assertFalse(m.canUndo());
	}

	@Test
	void multiSelectionMovePreservesOrderAndReorders() {
		tabs("a", "b", "c", "d");
		assertTrue(m.move(List.of(t("a"), t("c")), WorkspaceModel.ROOT, 4)); // to the end
		assertEquals(List.of(t("b"), t("d"), t("a"), t("c")), m.childrenOf(WorkspaceModel.ROOT));
		assertTrue(m.move(List.of(t("c")), WorkspaceModel.ROOT, 0));
		assertEquals(List.of(t("c"), t("b"), t("d"), t("a")), m.childrenOf(WorkspaceModel.ROOT));
		// moving down by one slot: insertion index counts the item's own old slot
		assertTrue(m.move(List.of(t("c")), WorkspaceModel.ROOT, 2));
		assertEquals(List.of(t("b"), t("c"), t("d"), t("a")), m.childrenOf(WorkspaceModel.ROOT));
	}

	@Test
	void duplicateItemsInSelectionAreMovedOnce() {
		tabs("a", "b");
		assertTrue(m.move(List.of(t("a"), t("a")), WorkspaceModel.ROOT, -1));
		assertEquals(2, m.childrenOf(WorkspaceModel.ROOT).size());
	}

	@Test
	void deleteFolderKeepsTabsAndSubfoldersInPlaceOfFolder() {
		tabs("a", "b", "c");
		String f = m.createFolder(WorkspaceModel.ROOT, "F");
		String sub = m.createFolder(f, "Sub");
		m.move(List.of(t("a")), f, -1);
		m.move(List.of(t("b")), sub, -1);
		// root: c, F  (a moved away)
		assertTrue(m.deleteFolder(f));
		assertNull(m.folder(f));
		assertEquals(WorkspaceModel.ROOT, m.folder(sub).parent());
		// root was [c, F]; F held [sub, a]: they take F's place, in order
		assertEquals(List.of(t("c"), Item.folder(sub), t("a")), m.childrenOf(WorkspaceModel.ROOT));
		assertEquals(WorkspaceModel.ROOT, m.tab(t("a").id()).container());
		assertEquals(sub, m.tab(t("b").id()).container());
		assertFalse(m.deleteFolder(f));
	}

	@Test
	void deletingNestedFolderMovesContentToParentFolder() {
		String a = m.createFolder(WorkspaceModel.ROOT, "A");
		String b = m.createFolder(a, "B");
		tabs("x");
		m.move(List.of(t("x")), b, -1);
		m.deleteFolder(b);
		assertEquals(a, m.tab(t("x").id()).container());
	}

	@Test
	void aliasPinAndRekeyKeepAssignment() {
		tabs("old");
		String f = m.createFolder(WorkspaceModel.ROOT, "F");
		m.move(List.of(t("old")), f, -1);
		m.setAlias(t("old").id(), "Nightly");
		m.setPinned(t("old").id(), true);
		m.renameTabKey(t("old").id(), t("new").id());
		assertNull(m.tab(t("old").id()));
		assertEquals(f, m.tab(t("new").id()).container());
		assertEquals("Nightly", m.tab(t("new").id()).alias());
		assertTrue(m.tab(t("new").id()).pinned());
		assertEquals(List.of(t("new")), m.childrenOf(f));
	}

	@Test
	void folderMoveRekeysManyTabsWithOneNotification() {
		tabs("a", "b", "c");
		String f = m.createFolder(WorkspaceModel.ROOT, "F");
		m.move(List.of(t("b")), f, -1);
		m.setPinned(t("a").id(), true);
		int[] fired = { 0 };
		m.addListener((containers, structural) -> fired[0]++);
		m.renameTabKeys(java.util.Map.of(t("a").id(), t("a2").id(), t("b").id(), t("b2").id(), "file:/unknown", t("x").id()));
		assertEquals(1, fired[0]);
		assertTrue(m.tab(t("a2").id()).pinned());
		assertEquals(List.of(t("b2")), m.childrenOf(f));
		assertNull(m.tab(t("x").id()));
		assertEquals(List.of(t("a2").id(), t("b2").id(), t("c").id()).stream().sorted().toList(),
				m.tabKeys().stream().sorted().toList());
	}

	@Test
	void rekeyOverStaleEntryReplacesIt() {
		tabs("a", "b");
		m.renameTabKey(t("a").id(), t("b").id());
		assertEquals(List.of(t("b")), m.childrenOf(WorkspaceModel.ROOT));
	}

	@Test
	void duplicateScriptNamesAreDistinctByKey() {
		m.ensureTab("file:/p1/Scripts/q.sql");
		m.ensureTab("file:/p2/Scripts/q.sql");
		String f = m.createFolder(WorkspaceModel.ROOT, "F");
		m.move(List.of(Item.tab("file:/p2/Scripts/q.sql")), f, -1);
		assertEquals(WorkspaceModel.ROOT, m.tab("file:/p1/Scripts/q.sql").container());
		assertEquals(f, m.tab("file:/p2/Scripts/q.sql").container());
	}

	@Test
	void undoRedoRestoreStructure() {
		tabs("a");
		String f = m.createFolder(WorkspaceModel.ROOT, "F");
		m.move(List.of(t("a")), f, -1);
		assertEquals("Move", m.undoLabel());
		assertTrue(m.undo());
		assertEquals(WorkspaceModel.ROOT, m.tab(t("a").id()).container());
		assertTrue(m.undo());
		assertNull(m.folder(f));
		assertTrue(m.redo());
		assertNotNull(m.folder(f));
		m.createFolder(WorkspaceModel.ROOT, "G");
		assertFalse(m.canRedo());
	}

	@Test
	void listenerReportsAffectedContainers() {
		tabs("a");
		String f = m.createFolder(WorkspaceModel.ROOT, "F");
		Set<String>[] seen = new Set[1];
		m.addListener((c, s) -> seen[0] = c);
		m.move(List.of(t("a")), f, -1);
		assertEquals(Set.of(WorkspaceModel.ROOT, f), seen[0]);
	}

	@Test
	void colorValidation() {
		String f = m.createFolder(WorkspaceModel.ROOT, "F");
		assertFalse(m.setFolderColor(f, "red"));
		assertTrue(m.setFolderColor(f, "#aabbcc"));
		assertTrue(m.setFolderColor(f, null));
		assertNull(m.folder(f).color());
	}

	@Test
	void largeModelStaysFast() {
		long t0 = System.nanoTime();
		String f = m.createFolder(WorkspaceModel.ROOT, "F");
		for (int i = 0; i < 500; i++) {
			m.ensureTab("file:/p/s" + i + ".sql");
		}
		List<Item> all = new java.util.ArrayList<>(m.childrenOf(WorkspaceModel.ROOT).stream()
				.filter(i -> i.kind() == WorkspaceModel.Kind.TAB).toList());
		assertTrue(m.move(all, f, -1));
		assertEquals(500, m.countTabs(f, null));
		assertTrue((System.nanoTime() - t0) / 1_000_000 < 2000);
	}

	@Test
	void undoKeepsConsoleTabsInTheirFolders() {
		WorkspaceModel m = new WorkspaceModel();
		String f = m.createFolder(WorkspaceModel.ROOT, "Work");
		m.ensureTab("mem:console-1");
		m.move(java.util.List.of(WorkspaceModel.Item.tab("mem:console-1")), f, -1);
		m.setAlias("mem:console-1", "Scratch");
		m.createFolder(WorkspaceModel.ROOT, "Other");
		assertTrue(m.undo()); // undoes only "Other"
		assertNotNull(m.tab("mem:console-1"));
		assertEquals(f, m.tab("mem:console-1").container());
		assertEquals("Scratch", m.tab("mem:console-1").alias());
	}

	@Test
	void archiveHidesFromCountsKeepsPlaceAndIsUndoable() {
		String a = m.createFolder(WorkspaceModel.ROOT, "A");
		tabs("x", "y");
		assertTrue(m.move(List.of(t("x"), t("y")), a, -1));
		assertTrue(m.setArchived(List.of(t("x")), true));
		assertFalse(m.setArchived(List.of(t("x")), true));
		assertEquals(1, m.countTabs(a, null));
		assertEquals(a, m.tab(t("x").id()).container()); // not moved
		assertEquals(0, m.indexOf(t("x")));
		assertTrue(m.setArchived(List.of(Item.folder(a)), true));
		assertEquals(0, m.countTabs(WorkspaceModel.ROOT, null));
		assertTrue(m.undo());
		assertFalse(m.folder(a).archived());
		assertTrue(m.setArchived(List.of(t("x")), false));
		assertEquals(2, m.countTabs(a, null));
	}

	@Test
	void archivedStateSurvivesSaveAndUndoSnapshot() {
		String a = m.createFolder(WorkspaceModel.ROOT, "A");
		tabs("x");
		m.setArchived(List.of(Item.folder(a), t("x")), true);
		WorkspaceModel back = new WorkspaceModel();
		WorkspaceStore.fromBytes(WorkspaceStore.toBytes(m), back);
		assertTrue(back.folder(a).archived());
		assertTrue(back.tab(t("x").id()).archived());
		assertFalse(back.setArchived(List.of(Item.folder("missing")), true));
	}

	@Test
	void folderNamesAreUniqueByTheirDirectory() {
		WorkspaceModel m = new WorkspaceModel();
		String sales = m.createFolder(WorkspaceModel.ROOT, "Sales");
		String second = m.createFolder(WorkspaceModel.ROOT, "sales");
		assertNotEquals(sales, second, "a taken name never returns the existing folder");
		assertEquals("sales (2)", m.folder(second).name(), "case only is the same directory: the new one is numbered");
		assertEquals(sales, m.siblingWithSameDiskName(WorkspaceModel.ROOT, "SALES ", null));
		String a = m.createFolder(WorkspaceModel.ROOT, "a:b");
		assertEquals("a_b (2)", m.folder(m.createFolder(WorkspaceModel.ROOT, "a_b")).name(), "':' becomes '_' on disk");
		assertNotNull(a);
		String other = m.createFolder(WorkspaceModel.ROOT, "Other");
		assertFalse(m.renameFolder(other, "SALES"), "rename into a taken name is refused");
		assertTrue(m.renameFolder(sales, "SALES"), "a folder may change the case of its own name");
		String nested = m.createFolder(sales, "Sales");
		assertEquals("Sales", m.folder(nested).name(), "the same name one level down is another directory");
	}

	@Test
	void numberingAFullLengthFolderNameTerminates() {
		WorkspaceModel m = new WorkspaceModel();
		String longName = "x".repeat(300);
		String a = m.createFolder(WorkspaceModel.ROOT, longName);
		String b = m.createFolder(WorkspaceModel.ROOT, longName);
		assertNotEquals(a, b);
		assertTrue(m.folder(b).name().endsWith(" (2)"));
		assertTrue(m.folder(b).name().length() <= m.folder(a).name().length());
	}
}
