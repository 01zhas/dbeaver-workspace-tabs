package com.abapblog.verticaltabs.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class RenamePairingTest {
	@Test
	void renamedFolderPairsItsFiles() {
		Map<String, String> m = RenamePairing.pair(List.of("/G/Scripts/Sales/q1/a.sql", "/G/Scripts/Sales/b.sql"),
				List.of("/G/Scripts/Sales2/q1/a.sql", "/G/Scripts/Sales2/b.sql"));
		assertEquals("/G/Scripts/Sales2/q1/a.sql", m.get("/G/Scripts/Sales/q1/a.sql"));
		assertEquals("/G/Scripts/Sales2/b.sql", m.get("/G/Scripts/Sales/b.sql"));
	}

	@Test
	void movedFileFollows() {
		Map<String, String> m = RenamePairing.pair(List.of("/G/Scripts/a/x.sql"), List.of("/G/Scripts/b/x.sql"));
		assertEquals("/G/Scripts/b/x.sql", m.get("/G/Scripts/a/x.sql"));
	}

	@Test
	void differentNamesAreNotPaired() {
		assertTrue(RenamePairing.pair(List.of("/G/Scripts/a/x.sql"), List.of("/G/Scripts/b/y.sql")).isEmpty());
	}

	@Test
	void ambiguousMatchIsLeftAlone() {
		assertTrue(RenamePairing.pair(List.of("/G/Scripts/a/x.sql"),
				List.of("/G/Scripts/b/x.sql", "/G/Scripts/c/x.sql")).isEmpty());
	}

	@Test
	void betterMatchWins() {
		Map<String, String> m = RenamePairing.pair(List.of("/G/Scripts/Sales/q1/x.sql"),
				List.of("/G/Scripts/Other/x.sql", "/G/Scripts/Sales2/q1/x.sql"));
		assertEquals("/G/Scripts/Sales2/q1/x.sql", m.get("/G/Scripts/Sales/q1/x.sql"));
	}
}
