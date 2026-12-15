package com.abapblog.verticaltabs;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Menu items bound to an undefined command are shown disabled; catch that statically. */
class PluginXmlTest {
	@Test
	void everyMenuCommandIsDefined() throws Exception {
		Document d = DocumentBuilderFactory.newInstance().newDocumentBuilder()
				.parse(Files.newInputStream(Path.of("VerticalTabs/plugin.xml")));
		Set<String> defined = new HashSet<>();
		NodeList ids = d.getElementsByTagName("command");
		for (int i = 0; i < ids.getLength(); i++) {
			Element e = (Element) ids.item(i);
			if (e.hasAttribute("id")) {
				defined.add(e.getAttribute("id"));
				assertTrue(e.hasAttribute("defaultHandler") || e.getAttribute("id").isEmpty(),
						"command without handler: " + e.getAttribute("id"));
			}
		}
		for (int i = 0; i < ids.getLength(); i++) {
			Element e = (Element) ids.item(i);
			if (e.hasAttribute("commandId")) {
				assertTrue(defined.contains(e.getAttribute("commandId")),
						"undefined command: " + e.getAttribute("commandId"));
			}
		}
	}
}
