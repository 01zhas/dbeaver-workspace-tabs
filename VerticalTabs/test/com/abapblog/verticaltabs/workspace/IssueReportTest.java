package com.abapblog.verticaltabs.workspace;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

class IssueReportTest {
	@Test
	void sanitizeRemovesSensitiveText() {
		String in = "open /Users/alice/Projects/x.sql and C:\\Users\\Bob\\a.sql jdbc:postgresql://db.corp:5432/sales?password=hunter2 "
				+ "mail a.b@corp.com host 10.1.2.3 password=abc123 'SELECT * FROM t' key AbCdEfGhIjKlMnOpQrStUvWxYz012345";
		String out = IssueReport.sanitize(in, "alice");
		for (String leak : new String[] { "alice", "Bob", "db.corp", "hunter2", "a.b@corp.com", "10.1.2.3", "abc123", "SELECT", "AbCdEf" }) {
			assertFalse(out.contains(leak), leak + " leaked: " + out);
		}
	}

	@Test
	void logExcerptKeepsClassesAndFramesDropsMessages() {
		String log = "!ENTRY com.abapblog.verticaltabs 4 0 2026-12-13 10:00:00.000\n!MESSAGE failed on SELECT secret FROM orders\n"
				+ "!STACK 0\njava.lang.IllegalStateException: connection 'Prod DB' lost\n\tat com.abapblog.verticaltabs.tree.X.run(X.java:12)\n"
				+ "Caused by: java.io.IOException: /Users/alice/f\n\tat a.B.c(B.java:3)\n"
				+ "!ENTRY other.bundle 4 0 2026-12-13 10:00:01.000\n!MESSAGE unrelated\n";
		String out = IssueReport.logExcerpt(log, List.of("com.abapblog.verticaltabs"), 5);
		assertTrue(out.contains("java.lang.IllegalStateException"));
		assertTrue(out.contains("at com.abapblog.verticaltabs.tree.X.run"));
		assertTrue(out.contains("Caused by: java.io.IOException"));
		for (String leak : new String[] { "SELECT", "Prod DB", "alice", "unrelated", "failed on" }) {
			assertFalse(out.contains(leak), leak + " leaked: " + out);
		}
	}

	@Test
	void messageContinuationsLookingLikeFramesAreDropped() {
		String log = "!ENTRY com.abapblog.verticaltabs 4 0 2026-12-13 10:00:00.000\n!MESSAGE Failed\nat /home/alice/private.sql password=hunter2\n... 3 more\n"
				+ "!STACK 0\njava.lang.Error: x\n\tat a.B.c(B.java:3)\n\tat /home/alice/x password=hunter2\n\t... 2 more\n";
		String out = IssueReport.logExcerpt(log, List.of("com.abapblog.verticaltabs"), 5);
		assertFalse(out.contains("alice") || out.contains("hunter2") || out.contains("3 more"), out);
		assertTrue(out.contains("at a.B.c(B.java:3)") && out.contains("... 2 more"), out);
	}

	@Test
	void urlIsEncodedAndTruncated() {
		String url = IssueReport.issueUrl("https://github.com/o/r", "A b", "x".repeat(100), 10);
		assertTrue(url.startsWith("https://github.com/o/r/issues/new?labels=bug&title=A%20b&body=xxxxxxxxxx"));
	}
}
