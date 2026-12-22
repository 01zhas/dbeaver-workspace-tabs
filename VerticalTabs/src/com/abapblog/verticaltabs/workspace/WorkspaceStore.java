package com.abapblog.verticaltabs.workspace;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import com.abapblog.verticaltabs.workspace.WorkspaceModel.Item;
import com.abapblog.verticaltabs.workspace.WorkspaceModel.Kind;

/**
 * XML persistence of a {@link WorkspaceModel}. Plain JDK, no Eclipse types.
 *
 * <p>
 * Writes are atomic (temp file + move) and keep one backup. A damaged file is
 * quarantined (never deleted) and the backup, or an empty model, is used
 * instead. Only SQL-free metadata is stored: keys, names, colors, order.
 * Upstream VerticalTabs state is migrated on first start.
 */
public final class WorkspaceStore {
	public static final int VERSION = 1;
	public static final String FILE = "workspace-state.xml";
	private static final String UPSTREAM_FILE = "contentProviderMemento.xml";
	private static final int KEEP_QUARANTINED = 3;

	public enum LoadResult {
		LOADED, EMPTY_NEW, MIGRATED_UPSTREAM, RECOVERED_FROM_BACKUP, RESET_AFTER_CORRUPTION
	}

	private WorkspaceStore() {
	}

	// ---------------------------------------------------------- serialisation

	static byte[] toBytes(WorkspaceModel model) {
		return toBytes(model, false);
	}

	/** {@code all}: also tabs that do not survive a restart (consoles); undo snapshots need them. */
	static byte[] toBytes(WorkspaceModel model, boolean all) {
		try {
			Document doc = newBuilder().newDocument();
			Element root = doc.createElement("workspace");
			root.setAttribute("version", Integer.toString(VERSION));
			doc.appendChild(root);
			writeContainer(doc, root, model, WorkspaceModel.ROOT, all);
			Transformer t = TransformerFactory.newInstance().newTransformer();
			t.setOutputProperty(OutputKeys.INDENT, "yes");
			t.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			t.transform(new DOMSource(doc), new StreamResult(out));
			return out.toByteArray();
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * A file name can hold characters XML 1.0 cannot store (control characters, lone surrogates). Writing one would make
	 * every save and undo snapshot throw; the entry is written with U+FFFD instead and simply comes back as a new tab.
	 */
	static String xmlSafe(String s) {
		StringBuilder sb = new StringBuilder(s.length());
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
				sb.append(c).append(s.charAt(++i));
			} else {
				boolean illegal = c < 0x20 && c != '\t' && c != '\n' && c != '\r' || Character.isSurrogate(c) || c == '\uFFFE' || c == '\uFFFF';
				sb.append(illegal ? '\uFFFD' : c);
			}
		}
		return sb.toString();
	}

	private static void writeContainer(Document doc, Element parent, WorkspaceModel model, String container, boolean all) {
		for (Item item : model.childrenOf(container)) {
			if (item.kind() == Kind.FOLDER) {
				WorkspaceModel.Folder f = model.folder(item.id());
				Element e = doc.createElement("folder");
				e.setAttribute("id", f.id());
				e.setAttribute("name", f.name());
				if (f.color() != null) {
					e.setAttribute("color", f.color());
				}
				e.setAttribute("expanded", Boolean.toString(f.expanded()));
				if (f.archived()) {
					e.setAttribute("archived", "true");
				}
				parent.appendChild(e);
				writeContainer(doc, e, model, f.id(), all);
			} else if (all || EditorKey.isPersistent(item.id())) {
				WorkspaceModel.TabInfo t = model.tab(item.id());
				Element e = doc.createElement("tab");
				e.setAttribute("key", xmlSafe(item.id()));
				if (t.alias() != null) {
					e.setAttribute("alias", t.alias());
				}
				if (t.pinned()) {
					e.setAttribute("pinned", "true");
				}
				if (t.archived()) {
					e.setAttribute("archived", "true");
				}
				if (t.closed()) {
					e.setAttribute("closed", "true");
				}
				if (t.live()) {
					e.setAttribute("live", "true");
				}
				parent.appendChild(e);
			}
		}
	}

	static void fromBytes(byte[] bytes, WorkspaceModel model) {
		try {
			DocumentBuilder b = newBuilder();
			b.setErrorHandler(null);
			Document doc = b.parse(new ByteArrayInputStream(bytes));
			Element root = doc.getDocumentElement();
			if (!"workspace".equals(root.getTagName())) {
				throw new IllegalStateException("Not a workspace state file");
			}
			int version = Integer.parseInt(root.getAttribute("version"));
			if (version > VERSION) {
				throw new IllegalStateException("State written by a newer version");
			}
			model.clear();
			readContainer(root, model, WorkspaceModel.ROOT, 0);
			model.validate();
		} catch (RuntimeException e) {
			throw e;
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private static void readContainer(Element parent, WorkspaceModel model, String container, int depth) {
		if (depth > 64) {
			throw new IllegalStateException("Folder nesting too deep");
		}
		for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
			if (!(n instanceof Element e)) {
				continue;
			}
			if ("folder".equals(e.getTagName())) {
				String id = e.getAttribute("id");
				String name = WorkspaceModel.cleanName(e.getAttribute("name"));
				if (id.isEmpty() || name.isEmpty()) {
					throw new IllegalStateException("Folder without id or name");
				}
				String color = e.getAttribute("color");
				model.loadFolder(id, container, name, color.matches("#[0-9A-Fa-f]{6}") ? color : null,
						!"false".equals(e.getAttribute("expanded")), "true".equals(e.getAttribute("archived")));
				readContainer(e, model, id, depth + 1);
			} else if ("tab".equals(e.getTagName())) {
				String key = e.getAttribute("key");
				if (!key.isEmpty()) {
					String alias = e.hasAttribute("alias") ? WorkspaceModel.cleanName(e.getAttribute("alias")) : null;
					model.loadTab(key, container, alias == null || alias.isEmpty() ? null : alias,
							"true".equals(e.getAttribute("pinned")), "true".equals(e.getAttribute("archived")),
							"true".equals(e.getAttribute("closed")), "true".equals(e.getAttribute("live")));
				}
			}
		}
	}

	private static DocumentBuilder newBuilder() throws Exception {
		DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
		f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
		f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		f.setXIncludeAware(false);
		f.setExpandEntityReferences(false);
		return f.newDocumentBuilder();
	}

	// -------------------------------------------------------------- file I/O

	/**
	 * Loads state from {@code dir}. Never throws for bad data: a damaged file is
	 * moved aside and the best remaining source is used.
	 */
	public static LoadResult load(Path dir, WorkspaceModel model) {
		Path file = dir.resolve(FILE);
		Path backup = dir.resolve(FILE + ".bak");
		boolean hadFile = Files.exists(file);
		if (hadFile) {
			if (tryRead(file, model)) {
				return LoadResult.LOADED;
			}
			quarantine(file);
		}
		if (Files.exists(backup) && tryRead(backup, model)) {
			return LoadResult.RECOVERED_FROM_BACKUP;
		}
		model.clear();
		Path upstream = dir.resolve(UPSTREAM_FILE);
		if (!hadFile && Files.exists(upstream)) {
			try {
				byte[] bytes = Files.readAllBytes(upstream);
				if (UpstreamMigration.migrate(bytes, model)) {
					model.validate();
					return LoadResult.MIGRATED_UPSTREAM;
				}
			} catch (Exception e) {
				model.clear();
			}
		}
		return hadFile ? LoadResult.RESET_AFTER_CORRUPTION : LoadResult.EMPTY_NEW;
	}

	private static boolean tryRead(Path p, WorkspaceModel model) {
		try {
			fromBytes(Files.readAllBytes(p), model);
			return true;
		} catch (Exception e) {
			model.clear();
			return false;
		}
	}

	private static void quarantine(Path file) {
		try {
			Path target = file.resolveSibling(file.getFileName() + ".corrupt-" + System.currentTimeMillis());
			Files.move(file, target, StandardCopyOption.REPLACE_EXISTING);
			List<Path> old = new ArrayList<>();
			try (DirectoryStream<Path> ds = Files.newDirectoryStream(file.getParent(), FILE + ".corrupt-*")) {
				ds.forEach(old::add);
			}
			old.sort(Comparator.comparing(Path::toString).reversed());
			for (int i = KEEP_QUARANTINED; i < old.size(); i++) {
				Files.deleteIfExists(old.get(i));
			}
		} catch (IOException ignored) {
			// best effort: a failed quarantine must not block startup
		}
	}

	/** Atomically writes a snapshot produced by {@link #snapshot}. Safe off the UI thread. */
	public static void write(Path dir, byte[] snapshot) throws IOException {
		Files.createDirectories(dir);
		Path file = dir.resolve(FILE);
		Path tmp = dir.resolve(FILE + ".tmp");
		Files.write(tmp, snapshot);
		if (Files.exists(file)) {
			Files.copy(file, dir.resolve(FILE + ".bak"), StandardCopyOption.REPLACE_EXISTING);
		}
		try {
			Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	/** Immutable copy of the model for a background write. Call on the UI thread. */
	public static byte[] snapshot(WorkspaceModel model) {
		return toBytes(model);
	}

	// ------------------------------------------------------ upstream import

	/** Reads the old VerticalTabs {@code contentProviderMemento.xml}. */
	static final class UpstreamMigration {
		private UpstreamMigration() {
		}

		static boolean migrate(byte[] bytes, WorkspaceModel model) throws Exception {
			Document doc = newBuilder().parse(new ByteArrayInputStream(bytes));
			Element nodes = first(first(doc.getDocumentElement(), "TreeContentProvider"), "TreeNodes");
			if (nodes == null) {
				return false;
			}
			record Tab(String key, int sort, String alias, boolean pinned) {
			}
			Map<String, Tab> tabsById = new HashMap<>();
			for (Element t : children(first(nodes, "TabNodes"), "TabNode")) {
				String path = t.getAttribute("Path");
				if (path.isEmpty() || !path.startsWith("/")) {
					continue; // no stable identity upstream either
				}
				String manual = t.getAttribute("ManualName");
				tabsById.put(t.getAttribute("id"), new Tab("file:" + path, intAttr(t, "SortIndex"),
						manual.isEmpty() ? null : manual, "true".equals(t.getAttribute("Pinned"))));
			}
			List<Element> groups = new ArrayList<>(children(first(nodes, "GroupNodes"), "GroupNode"));
			groups.sort(Comparator.comparingInt(g -> intAttr(g, "SortIndex")));
			java.util.Set<String> placed = new java.util.HashSet<>();
			List<Tab> rootTabs = new ArrayList<>(tabsById.values());
			for (Element g : groups) {
				String name = WorkspaceModel.cleanName(g.getAttribute("Name"));
				String id = java.util.UUID.nameUUIDFromBytes(("upstream:" + g.getAttribute("id")).getBytes(StandardCharsets.UTF_8))
						.toString();
				model.loadFolder(id, WorkspaceModel.ROOT, name.isEmpty() ? "Group" : name, null,
						"true".equals(g.getAttribute("Expanded")));
				for (Element c : children(g, "GroupNodeChild")) {
					Tab t = tabsById.get(c.getAttribute("id"));
					if (t != null && placed.add(t.key())) {
						model.loadTab(t.key(), id, t.alias(), t.pinned());
						rootTabs.remove(t);
					}
				}
			}
			rootTabs.sort(Comparator.comparingInt(Tab::sort));
			for (Tab t : rootTabs) {
				if (placed.add(t.key())) {
					model.loadTab(t.key(), WorkspaceModel.ROOT, t.alias(), t.pinned());
				}
			}
			return true;
		}

		private static int intAttr(Element e, String name) {
			try {
				return Integer.parseInt(e.getAttribute(name));
			} catch (NumberFormatException ex) {
				return Integer.MAX_VALUE;
			}
		}

		private static Element first(Element parent, String tag) {
			for (Element e : children(parent, tag)) {
				return e;
			}
			return null;
		}

		private static List<Element> children(Element parent, String tag) {
			List<Element> list = new ArrayList<>();
			if (parent == null) {
				return list;
			}
			NodeList nl = parent.getChildNodes();
			for (int i = 0; i < nl.getLength(); i++) {
				if (nl.item(i) instanceof Element e && tag.equals(e.getTagName())) {
					list.add(e);
				}
			}
			return list;
		}
	}
}
