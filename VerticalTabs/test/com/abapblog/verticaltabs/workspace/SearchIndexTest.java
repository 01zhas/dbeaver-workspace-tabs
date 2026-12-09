package com.abapblog.verticaltabs.workspace;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.abapblog.verticaltabs.workspace.SearchIndex.Field;
import com.abapblog.verticaltabs.workspace.SearchIndex.Match;

class SearchIndexTest {
	private final SearchIndex idx = new SearchIndex();
	private final Map<String, String> folders = Map.of("k2", "Reports / Monthly");

	private List<Match> q(String s) {
		return idx.search(s, k -> k.equals("k1") ? "Orders.sql" : "scratch", k -> folders.getOrDefault(k, ""));
	}

	private void fill() {
		idx.put("k1", "Orders.sql", "Prod PG");
		idx.putText("k1", "SELECT *\nFROM public.Customers c\nJOIN sales.invoices i ON i.cid = c.id");
		idx.put("k2", "scratch", "Dev MySQL");
		idx.putText("k2", "select 1");
	}

	@Test
	void caseInsensitiveSubstringAcrossAllFields() {
		fill();
		assertEquals(1, q("ORDERS").size()); // name
		assertEquals(1, q("monthly").size()); // folder
		assertEquals("k2", q("mysql").get(0).key()); // connection
		Match m = q("SALES.INVOICES").get(0); // schema.table in SQL
		assertEquals("k1", m.key());
		assertEquals(3, m.firstSqlLine());
		assertTrue(m.snippet().startsWith("JOIN sales.invoices"));
		assertEquals(new SearchIndex.Range(2, 6), q("DERS").get(0).ranges().get(Field.NAME).get(0));
	}

	@Test
	void allWordsMustMatchInAnyField() {
		fill();
		assertEquals(1, q("customers prod").size()); // SQL + connection
		assertEquals(0, q("customers mysql").size());
	}

	@Test
	void blankAndMissAreEmpty() {
		fill();
		assertTrue(q("   ").isEmpty());
		assertTrue(q("zzzz").isEmpty());
	}

	@Test
	void textUpdateReplacesOldContent() {
		fill();
		idx.putText("k1", "SELECT 42");
		assertTrue(q("customers").isEmpty());
		assertEquals(1, q("42").size());
	}

	@Test
	void renameAndRemove() {
		fill();
		idx.rename("k1", "k9");
		assertEquals("k9", q("customers").get(0).key());
		idx.remove("k9");
		assertTrue(q("customers").isEmpty());
	}

	@Test
	void hugeDocumentIsCappedButStillSearchable() {
		StringBuilder b = new StringBuilder();
		while (b.length() < SearchIndex.MAX_INDEXED_CHARS + 1000) {
			b.append("select needle from t;\n");
		}
		idx.putText("big", b);
		List<Match> r = idx.search("needle", k -> "big", k -> "");
		assertEquals(1, r.size());
		assertTrue(r.get(0).truncated());
	}

	@Test
	void lengthChangingCaseFoldingKeepsOffsetsAligned() {
		idx.putText("k", "İSTANBUL select x"); // 'İ' lowercases to two chars in some locales
		List<Match> r = idx.search("select", k -> "n", k -> "");
		assertEquals(1, r.size());
		assertEquals(9, r.get(0).ranges().get(Field.SQL).get(0).start());
	}

	@Test
	void searchSpeed500EditorsOf20kb() {
		StringBuilder sql = new StringBuilder();
		while (sql.length() < 20_000) {
			sql.append("SELECT a, b, c FROM schema_x.table_y WHERE z = 1;\n");
		}
		for (int i = 0; i < 500; i++) {
			idx.put("k" + i, "script" + i, "conn" + i % 5);
			idx.putText("k" + i, sql + (i == 499 ? "SELECT needle_here" : ""));
		}
		long t = System.nanoTime();
		List<Match> r = idx.search("needle_here", k -> k, k -> "");
		long ms = (System.nanoTime() - t) / 1_000_000;
		assertEquals(1, r.size());
		assertTrue(ms < 100, "search took " + ms + " ms");
	}
}
