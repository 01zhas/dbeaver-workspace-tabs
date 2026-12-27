package com.abapblog.verticaltabs.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

class ConsoleRescueTest {
	private static final LocalDateTime T = LocalDateTime.of(2026, 12, 25, 14, 7);

	@Test
	void nameHasConnectionAndTime() {
		assertEquals("Console StarRocks 2026-12-25 14-07.sql", ConsoleRescue.fileName("StarRocks", T));
	}

	@Test
	void nameWithoutConnectionAndWithBadCharacters() {
		assertEquals("Console 2026-12-25 14-07.sql", ConsoleRescue.fileName(null, T));
		assertEquals("Console a_b_c 2026-12-25 14-07.sql", ConsoleRescue.fileName("a:b/c", T));
	}
}
