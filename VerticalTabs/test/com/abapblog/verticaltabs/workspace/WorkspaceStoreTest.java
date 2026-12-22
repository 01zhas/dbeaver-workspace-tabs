package com.abapblog.verticaltabs.workspace;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.abapblog.verticaltabs.workspace.WorkspaceModel.Item;
import com.abapblog.verticaltabs.workspace.WorkspaceStore.LoadResult;

class WorkspaceStoreTest {
	@TempDir
	Path dir;

	private WorkspaceModel sample() {
		WorkspaceModel m = new WorkspaceModel();
		String a = m.createFolder(WorkspaceModel.ROOT, "Reports & <Ad-hoc> \"x\"");
		String b = m.createFolder(a, "Monthly");
		m.setFolderColor(b, "#112233");
		m.setExpanded(b, false);
		m.ensureTab("file:/proj/Scripts/a.sql");
		m.ensureTab("file:/proj/Scripts/b.sql");
		m.ensureTab("mem:console-1");
		m.move(List.of(Item.tab("file:/proj/Scripts/a.sql")), b, -1);
		m.setAlias("file:/proj/Scripts/b.sql", "Nightly ünïcode");
		m.setPinned("file:/proj/Scripts/b.sql", true);
		return m;
	}

	@Test
	void roundTripKeepsHierarchyOrderColorsAliasesPinsAndExpansion() throws Exception {
		WorkspaceModel m = sample();
		WorkspaceStore.write(dir, WorkspaceStore.snapshot(m));
		WorkspaceModel r = new WorkspaceModel();
		assertEquals(LoadResult.LOADED, WorkspaceStore.load(dir, r));
		assertEquals(2, r.folders().size());
		WorkspaceModel.Folder b = r.folders().stream().filter(f -> f.name().equals("Monthly")).findFirst().get();
		assertEquals("#112233", b.color());
		assertFalse(b.expanded());
		assertEquals("Reports & <Ad-hoc> \"x\"", r.folder(b.parent()).name());
		assertEquals(b.id(), r.tab("file:/proj/Scripts/a.sql").container());
		assertEquals("Nightly ünïcode", r.tab("file:/proj/Scripts/b.sql").alias());
		assertTrue(r.tab("file:/proj/Scripts/b.sql").pinned());
		assertNull(r.tab("mem:console-1"), "memory keys must not survive a restart");
	}

	@Test
	void closedRowsSurviveRestartAndAreNotPrunedOrUndone() throws Exception {
		WorkspaceModel m = sample();
		String key = "file:/proj/Scripts/a.sql";
		m.setClosed(key, true);
		WorkspaceStore.write(dir, WorkspaceStore.snapshot(m));
		WorkspaceModel r = new WorkspaceModel();
		assertEquals(LoadResult.LOADED, WorkspaceStore.load(dir, r));
		assertTrue(r.tab(key).closed());
		assertFalse(r.tab("file:/proj/Scripts/b.sql").closed());
		// undo history must not reopen or close rows
		r.setAlias(key, "x");
		r.setClosed(key, false);
		r.setClosed("file:/proj/Scripts/b.sql", true);
		assertTrue(r.undo());
		assertFalse(r.tab(key).closed());
		assertTrue(r.tab("file:/proj/Scripts/b.sql").closed());
	}

	@Test
	void liveFlagSurvivesRestartAndIsClearedByClose() throws Exception {
		WorkspaceModel m = sample();
		String key = "file:/proj/Scripts/a.sql";
		m.setLive(key, true);
		WorkspaceStore.write(dir, WorkspaceStore.snapshot(m));
		WorkspaceModel r = new WorkspaceModel();
		assertEquals(LoadResult.LOADED, WorkspaceStore.load(dir, r));
		assertTrue(r.tab(key).live());
		assertFalse(r.tab("file:/proj/Scripts/b.sql").live());
		r.setClosed(key, true);
		assertFalse(r.tab(key).live(), "closing on purpose ends the lost-script guard");
		// a cancelled close (closed, then open again) is live again
		r.setClosed(key, false);
		assertTrue(r.tab(key).live());
		// undo must not take the flag of the snapshot: it follows the editors, like the closed flag
		r.setAlias(key, "x");
		r.setLive("file:/proj/Scripts/b.sql", true);
		assertTrue(r.undo());
		assertTrue(r.tab(key).live());
		assertTrue(r.tab("file:/proj/Scripts/b.sql").live());
		// a script opened after the change and absent from the undo snapshot keeps its flag through undo and redo
		String late = "file:/proj/Scripts/late.sql";
		r.setAlias(key, "y");
		r.ensureTab(late);
		r.setLive(late, true);
		assertTrue(r.undo());
		assertTrue(r.redo());
		assertTrue(r.tab(late).live(), "undo and redo dropped the flag of a script opened meanwhile");
		// renaming an open script moves its flag with it; a later undo keeps it
		String moved = "file:/proj/Scripts/moved.sql";
		r.renameTabKey(late, moved);
		r.setAlias(moved, "z");
		assertTrue(r.undo());
		assertTrue(r.tab(moved).live(), "undo dropped the flag of a renamed open script");
	}

	@Test
	void storedFileContainsNoSqlOnlyMetadata() throws Exception {
		WorkspaceStore.write(dir, WorkspaceStore.snapshot(sample()));
		String xml = Files.readString(dir.resolve(WorkspaceStore.FILE));
		assertTrue(xml.contains("<workspace"));
		assertFalse(xml.toLowerCase().contains("select "));
	}

	@Test
	void corruptFileIsQuarantinedAndBackupUsed() throws Exception {
		WorkspaceStore.write(dir, WorkspaceStore.snapshot(sample()));
		WorkspaceStore.write(dir, WorkspaceStore.snapshot(sample())); // creates .bak
		Files.writeString(dir.resolve(WorkspaceStore.FILE), "<workspace version=\"1\"><folder id=");
		WorkspaceModel r = new WorkspaceModel();
		assertEquals(LoadResult.RECOVERED_FROM_BACKUP, WorkspaceStore.load(dir, r));
		assertEquals(2, r.folders().size());
		try (Stream<Path> s = Files.list(dir)) {
			assertTrue(s.anyMatch(p -> p.getFileName().toString().contains(".corrupt-")), "damaged file kept for inspection");
		}
	}

	@Test
	void corruptWithoutBackupResetsToEmptyButNeverThrows() throws Exception {
		Files.writeString(dir.resolve(WorkspaceStore.FILE), "\u0000garbage");
		WorkspaceModel r = new WorkspaceModel();
		assertEquals(LoadResult.RESET_AFTER_CORRUPTION, WorkspaceStore.load(dir, r));
		assertTrue(r.folders().isEmpty());
	}

	@Test
	void missingFileIsEmptyNew() {
		assertEquals(LoadResult.EMPTY_NEW, WorkspaceStore.load(dir, new WorkspaceModel()));
	}

	@Test
	void futureVersionIsNotMisread() throws Exception {
		Files.writeString(dir.resolve(WorkspaceStore.FILE), "<workspace version=\"99\"/>");
		assertEquals(LoadResult.RESET_AFTER_CORRUPTION, WorkspaceStore.load(dir, new WorkspaceModel()));
	}

	@Test
	void entityExpansionAndDoctypeAreRejected() throws Exception {
		Files.writeString(dir.resolve(WorkspaceStore.FILE),
				"<!DOCTYPE workspace [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><workspace version=\"1\"><tab key=\"&x;\"/></workspace>");
		WorkspaceModel r = new WorkspaceModel();
		assertEquals(LoadResult.RESET_AFTER_CORRUPTION, WorkspaceStore.load(dir, r));
		assertTrue(r.tabKeys().isEmpty());
	}

	@Test
	void duplicateTabKeysAndFolderIdsInDamagedFileDoNotCrash() throws Exception {
		Files.writeString(dir.resolve(WorkspaceStore.FILE), "<workspace version=\"1\"><tab key=\"file:/a\"/><tab key=\"file:/a\"/>"
				+ "<folder id=\"1\" name=\"F\"><tab key=\"file:/a\"/></folder></workspace>");
		WorkspaceModel r = new WorkspaceModel();
		assertEquals(LoadResult.LOADED, WorkspaceStore.load(dir, r));
		assertEquals(1, r.tabKeys().size());
		assertEquals(1, r.folders().size());
	}

	@Test
	void absurdNestingIsRejected() throws Exception {
		StringBuilder b = new StringBuilder("<workspace version=\"1\">");
		for (int i = 0; i < 200; i++) {
			b.append("<folder id=\"f").append(i).append("\" name=\"n\">");
		}
		for (int i = 0; i < 200; i++) {
			b.append("</folder>");
		}
		b.append("</workspace>");
		Files.writeString(dir.resolve(WorkspaceStore.FILE), b.toString());
		assertEquals(LoadResult.RESET_AFTER_CORRUPTION, WorkspaceStore.load(dir, new WorkspaceModel()));
	}

	@Test
	void migratesUpstreamVerticalTabsState() throws Exception {
		String xml = """
				<?xml version="1.0" encoding="UTF-8"?>
				<viewState>
				 <TreeContentProvider id="p"><TreeNodes id="n">
				  <TabNodes id="t">
				   <TabNode id="T1" Name="a.sql" ManualName="My A" EditorID="x" Project="P" Path="/P/Scripts/a.sql" SortIndex="2" Pinned="true"/>
				   <TabNode id="T2" Name="b.sql" ManualName="" EditorID="x" Project="P" Path="/P/Scripts/b.sql" SortIndex="1" Pinned="false"/>
				   <TabNode id="T3" Name="c.sql" ManualName="" EditorID="x" Project="" Path="" SortIndex="0" Pinned="false"/>
				  </TabNodes>
				  <GroupNodes id="g"><GroupNode id="G1" Name="Old group" SortIndex="0" Expanded="true"><GroupNodeChild id="T1"/></GroupNode></GroupNodes>
				 </TreeNodes></TreeContentProvider>
				</viewState>""";
		Files.writeString(dir.resolve("contentProviderMemento.xml"), xml, StandardCharsets.UTF_8);
		WorkspaceModel r = new WorkspaceModel();
		assertEquals(LoadResult.MIGRATED_UPSTREAM, WorkspaceStore.load(dir, r));
		WorkspaceModel.Folder g = r.folders().iterator().next();
		assertEquals("Old group", g.name());
		assertEquals(g.id(), r.tab("file:/P/Scripts/a.sql").container());
		assertEquals("My A", r.tab("file:/P/Scripts/a.sql").alias());
		assertTrue(r.tab("file:/P/Scripts/a.sql").pinned());
		assertEquals(WorkspaceModel.ROOT, r.tab("file:/P/Scripts/b.sql").container());
		assertEquals(2, r.tabKeys().size(), "tab without a path has no stable identity and is skipped");
		// the old file is left untouched for rollback
		assertTrue(Files.exists(dir.resolve("contentProviderMemento.xml")));
	}

	@Test
	void migrationRunsOnlyOnce() throws Exception {
		Files.writeString(dir.resolve("contentProviderMemento.xml"), "<viewState><TreeContentProvider id=\"p\"><TreeNodes id=\"n\"/></TreeContentProvider></viewState>");
		WorkspaceModel r = new WorkspaceModel();
		WorkspaceStore.load(dir, r);
		WorkspaceStore.write(dir, WorkspaceStore.snapshot(r));
		assertEquals(LoadResult.LOADED, WorkspaceStore.load(dir, new WorkspaceModel()));
	}

	@Test
	void concurrentWritesLeaveAValidFile() throws Exception {
		WorkspaceModel m = sample();
		byte[] snap = WorkspaceStore.snapshot(m);
		Thread[] ts = new Thread[8];
		for (int i = 0; i < ts.length; i++) {
			ts[i] = new Thread(() -> {
				try {
					for (int k = 0; k < 20; k++) {
						WorkspaceStore.write(dir, snap);
					}
				} catch (Exception e) {
					// a racing rename may lose; the file must still be valid
				}
			});
			ts[i].start();
		}
		for (Thread t : ts) {
			t.join();
		}
		assertEquals(LoadResult.LOADED, WorkspaceStore.load(dir, new WorkspaceModel()));
	}

	@Test
	void namesWithCharactersIllegalInXmlStillRoundTrip() throws Exception {
		WorkspaceModel m = new WorkspaceModel();
		m.createFolder(WorkspaceModel.ROOT, "lone \uD800 surrogate");
		m.createFolder(WorkspaceModel.ROOT, "non\uFFFEchar");
		m.createFolder(WorkspaceModel.ROOT, "emoji \uD83D\uDE00 ok");
		WorkspaceStore.write(dir, WorkspaceStore.snapshot(m));
		WorkspaceModel r = new WorkspaceModel();
		assertEquals(LoadResult.LOADED, WorkspaceStore.load(dir, r));
		assertEquals(3, r.folders().size());
		assertTrue(r.folders().stream().anyMatch(f -> f.name().contains("\uD83D\uDE00")));
	}

	@Test
	void fileNamesWithCharactersIllegalInXmlDoNotBreakSaving() {
		WorkspaceModel m = new WorkspaceModel();
		m.ensureTab("file:/p/a\u0001b.sql");
		m.ensureTab("file:/p/lone\uD800.sql");
		m.ensureTab("file:/p/ok.sql");
		WorkspaceModel r = new WorkspaceModel();
		assertDoesNotThrow(() -> WorkspaceStore.fromBytes(WorkspaceStore.snapshot(m), r));
		assertNotNull(r.tab("file:/p/ok.sql"));
		assertDoesNotThrow(() -> m.createFolder(WorkspaceModel.ROOT, "x")); // the undo snapshot is taken here
	}
}
