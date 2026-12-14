package com.abapblog.verticaltabs.workspace;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.abapblog.verticaltabs.workspace.NewScript.Choice;

class NewScriptTest {
	@Test
	void mostUsedFirstThenByName() {
		Map<String, Choice> m = new LinkedHashMap<>();
		m.put("a", new Choice("a", "Zeta", 2));
		m.put("b", new Choice("b", "alpha", 2));
		m.put("c", new Choice("c", "Prod", 5));
		m.put("d", new Choice("d", "Dev", 1));
		List<Choice> r = NewScript.rank(m);
		assertEquals(List.of("c", "b", "a", "d"), r.stream().map(Choice::id).toList());
	}

	@Test
	void emptyWithoutDbeaverData() {
		assertTrue(NewScript.rank(Map.of()).isEmpty());
	}
}
