package com.abapblog.verticaltabs.workspace;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/**
 * Virtual workspace organisation: nested folders, ordered tabs, aliases, pins.
 *
 * <p>
 * Pure Java, no SWT and no Eclipse dependency, so every rule is unit-testable.
 * Folders are organisational only: nothing here touches files or editors. Tabs
 * are identified by a stable key ({@link EditorKey}), never by display name.
 * Not thread-safe: use from the UI thread (the store takes snapshots).
 */
public final class WorkspaceModel {
	/** Id of the invisible root container. */
	public static final String ROOT = "";
	public static final int MAX_NAME = 120;
	private static final int UNDO_LIMIT = 50;
	/** Closed, unassigned tabs older than this many entries are forgotten. */
	private static final int MAX_KNOWN_TABS = 5000;

	public enum Kind {
		FOLDER, TAB
	}

	/** A reference to a folder or a tab inside a container. */
	public record Item(Kind kind, String id) {
		public static Item folder(String id) {
			return new Item(Kind.FOLDER, id);
		}

		public static Item tab(String key) {
			return new Item(Kind.TAB, key);
		}
	}

	public static final class Folder {
		final String id;
		String name;
		String color; // "#RRGGBB" or null
		boolean expanded = true;
		boolean archived;
		String parent = ROOT;

		Folder(String id, String name) {
			this.id = id;
			this.name = name;
		}

		public String id() {
			return id;
		}

		public String name() {
			return name;
		}

		public String color() {
			return color;
		}

		public boolean expanded() {
			return expanded;
		}

		public boolean archived() {
			return archived;
		}

		public String parent() {
			return parent;
		}
	}

	public static final class TabInfo {
		String alias;
		boolean pinned;
		boolean archived;
		/** The editor was closed on purpose (a folder was closed); the script stays listed as a row without editor. */
		boolean closed;
		/** An editor was open at the last save. If none is open after a start, the script stays as a row (no lost script). */
		boolean live;
		String container = ROOT;

		public String alias() {
			return alias;
		}

		public boolean pinned() {
			return pinned;
		}

		public boolean archived() {
			return archived;
		}

		public boolean closed() {
			return closed;
		}

		public boolean live() {
			return live;
		}

		public String container() {
			return container;
		}
	}

	/** What changed, so views can refresh only the affected containers. */
	public interface Listener {
		void changed(Set<String> affectedContainers, boolean structural);
	}

	private final Map<String, Folder> folders = new LinkedHashMap<>();
	private final Map<String, TabInfo> tabs = new LinkedHashMap<>();
	private final Map<String, List<Item>> children = new HashMap<>();
	private final List<Listener> listeners = new CopyOnWriteArrayList<>();
	private final Deque<byte[]> undo = new ArrayDeque<>();
	private final Deque<byte[]> redo = new ArrayDeque<>();
	private final Deque<String> undoLabels = new ArrayDeque<>();
	private boolean recording = true;
	private long revision;

	public WorkspaceModel() {
		children.put(ROOT, new ArrayList<>());
	}

	// ---------------------------------------------------------------- queries

	public long revision() {
		return revision;
	}

	public Folder folder(String id) {
		return folders.get(id);
	}

	public boolean hasFolder(String id) {
		return ROOT.equals(id) || folders.containsKey(id);
	}

	public Collection<Folder> folders() {
		return Collections.unmodifiableCollection(folders.values());
	}

	public TabInfo tab(String key) {
		return tabs.get(key);
	}

	public Set<String> tabKeys() {
		return Collections.unmodifiableSet(tabs.keySet());
	}

	public List<Item> childrenOf(String container) {
		List<Item> list = children.get(container);
		return list == null ? List.of() : Collections.unmodifiableList(list);
	}

	/** Container (ROOT or folder id) holding the item, or null if unknown. */
	public String containerOf(Item item) {
		if (item.kind() == Kind.FOLDER) {
			Folder f = folders.get(item.id());
			return f == null ? null : f.parent;
		}
		TabInfo t = tabs.get(item.id());
		return t == null ? null : t.container;
	}

	public int indexOf(Item item) {
		String c = containerOf(item);
		return c == null ? -1 : children.get(c).indexOf(item);
	}

	/** Folder names from the top down, excluding the root. */
	public List<String> pathOf(String folderId) {
		List<String> path = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		String id = folderId;
		while (id != null && !ROOT.equals(id) && seen.add(id)) {
			Folder f = folders.get(id);
			if (f == null) {
				break;
			}
			path.add(0, f.name);
			id = f.parent;
		}
		return path;
	}

	public String pathString(String folderId) {
		return String.join(" / ", pathOf(folderId));
	}

	/** Number of non-archived tabs (recursively) under a folder that satisfy {@code isOpen}. */
	public int countTabs(String folderId, Predicate<String> isOpen) {
		int n = 0;
		for (Item item : childrenOf(folderId)) {
			if (isArchived(item)) {
				continue; // archived scripts and folders do not count
			}
			if (item.kind() == Kind.TAB) {
				if (isOpen == null || isOpen.test(item.id())) {
					n++;
				}
			} else {
				n += countTabs(item.id(), isOpen);
			}
		}
		return n;
	}

	/** True when the item itself is archived (its own flag, not an ancestor's). */
	public boolean isArchived(Item item) {
		if (item.kind() == Kind.FOLDER) {
			Folder f = folders.get(item.id());
			return f != null && f.archived;
		}
		TabInfo t = tabs.get(item.id());
		return t != null && t.archived;
	}

	public boolean isDescendant(String folderId, String maybeAncestor) {
		Set<String> seen = new HashSet<>();
		String id = folderId;
		while (id != null && !ROOT.equals(id) && seen.add(id)) {
			if (id.equals(maybeAncestor)) {
				return true;
			}
			Folder f = folders.get(id);
			id = f == null ? null : f.parent;
		}
		return false;
	}

	// ------------------------------------------------------------- listeners

	public void addListener(Listener l) {
		listeners.add(l);
	}

	public void removeListener(Listener l) {
		listeners.remove(l);
	}

	private void fire(boolean structural, String... containers) {
		revision++;
		Set<String> set = new LinkedHashSet<>(List.of(containers));
		for (Listener l : listeners) {
			l.changed(set, structural);
		}
	}

	// --------------------------------------------------------------- folders

	/** Lone surrogates and U+FFFE/U+FFFF cannot be written to the XML state file; saving would fail for good. */
	private static String xmlSafe(String s) {
		StringBuilder sb = new StringBuilder(s.length());
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
				sb.append(c).append(s.charAt(++i));
			} else {
				sb.append(Character.isSurrogate(c) || c == '\uFFFE' || c == '\uFFFF' ? ' ' : c);
			}
		}
		return sb.toString();
	}

	public static String cleanName(String name) {
		if (name == null) {
			return "";
		}
		String n = xmlSafe(name.replaceAll("[\\p{Cntrl}]", " ")).trim();
		return n.length() > MAX_NAME ? n.substring(0, MAX_NAME).trim() : n;
	}

	public String createFolder(String parentId, String name) {
		return createFolder(parentId, name, UUID.randomUUID().toString());
	}

	String createFolder(String parentId, String name, String id) {
		if (!hasFolder(parentId)) {
			throw new IllegalArgumentException("Unknown parent folder");
		}
		String clean = cleanName(name);
		if (clean.isEmpty() || folders.containsKey(id)) {
			throw new IllegalArgumentException("Invalid folder");
		}
		// a folder is a directory below Scripts: a taken name (also by case) gets a number, never an existing folder
		String base = clean;
		for (int n = 2; siblingWithSameDiskName(parentId, clean, null) != null; n++) {
			String suffix = " (" + n + ")";
			clean = base.substring(0, Math.min(base.length(), MAX_NAME - suffix.length())).stripTrailing() + suffix;
		}
		checkpoint("Create folder");
		Folder f = new Folder(id, clean);
		f.parent = parentId;
		folders.put(id, f);
		children.put(id, new ArrayList<>());
		children.get(parentId).add(Item.folder(id));
		fire(true, parentId);
		return id;
	}

	/**
	 * Id of a folder next to the place of {@code name} whose directory below Scripts is the same one: names that
	 * differ only in case (Windows and macOS fold case) or in characters a directory name cannot hold.
	 */
	public String siblingWithSameDiskName(String parentId, String name, String exceptId) {
		String key = DiskSync.diskName(cleanName(name)).toLowerCase(java.util.Locale.ROOT);
		for (Item i : children.getOrDefault(parentId, List.of())) {
			if (i.kind() == Kind.FOLDER && !i.id().equals(exceptId)
					&& DiskSync.diskName(folders.get(i.id()).name).toLowerCase(java.util.Locale.ROOT).equals(key)) {
				return i.id();
			}
		}
		return null;
	}

	public boolean renameFolder(String id, String name) {
		Folder f = folders.get(id);
		String clean = cleanName(name);
		if (f == null || clean.isEmpty() || clean.equals(f.name) || siblingWithSameDiskName(f.parent, clean, id) != null) {
			return false;
		}
		checkpoint("Rename folder");
		f.name = clean;
		fire(false, f.parent);
		return true;
	}

	public boolean setFolderColor(String id, String color) {
		Folder f = folders.get(id);
		if (f == null || (color != null && !color.matches("#[0-9A-Fa-f]{6}"))) {
			return false;
		}
		if (Objects.equals(f.color, color)) {
			return false;
		}
		checkpoint("Folder color");
		f.color = color;
		fire(false, f.parent);
		return true;
	}

	/**
	 * Archives or restores items. Archived folders and scripts are only hidden
	 * from the view: nothing is deleted, moved or closed, and their place and
	 * order are kept, so restoring puts them back where they were.
	 */
	public boolean setArchived(Collection<Item> items, boolean archived) {
		List<Item> changed = new ArrayList<>();
		for (Item item : new LinkedHashSet<>(items)) {
			if (item.kind() == Kind.TAB) {
				ensureTab(item.id());
			}
			if (hasItem(item) && isArchived(item) != archived) {
				changed.add(item);
			}
		}
		if (changed.isEmpty()) {
			return false;
		}
		checkpoint(archived ? "Archive" : "Unarchive");
		Set<String> affected = new LinkedHashSet<>();
		for (Item item : changed) {
			if (item.kind() == Kind.FOLDER) {
				folders.get(item.id()).archived = archived;
			} else {
				tabs.get(item.id()).archived = archived;
			}
			affected.add(containerOf(item));
		}
		fire(true, affected.toArray(String[]::new));
		return true;
	}

	private boolean hasItem(Item item) {
		return item.kind() == Kind.FOLDER ? folders.containsKey(item.id()) : tabs.containsKey(item.id());
	}

	/** Expansion is UI state: not undoable and fires no structural change. */
	public void setExpanded(String id, boolean expanded) {
		Folder f = folders.get(id);
		if (f != null) {
			f.expanded = expanded;
			revision++;
		}
	}

	/**
	 * Removes a folder; its folders and tabs move to the parent at the folder's
	 * position. Nothing is closed or deleted.
	 */
	public boolean deleteFolder(String id) {
		Folder f = folders.get(id);
		if (f == null) {
			return false;
		}
		checkpoint("Delete folder");
		List<Item> parentList = children.get(f.parent);
		int pos = parentList.indexOf(Item.folder(id));
		parentList.remove(pos);
		for (Item item : children.remove(id)) {
			parentList.add(pos++, item);
			if (item.kind() == Kind.FOLDER) {
				folders.get(item.id()).parent = f.parent;
			} else {
				tabs.get(item.id()).container = f.parent;
			}
		}
		folders.remove(id);
		fire(true, f.parent, id);
		return true;
	}

	// ------------------------------------------------------------------ tabs

	/** Registers a tab at the end of the root if it is not known yet. */
	public TabInfo ensureTab(String key) {
		TabInfo t = tabs.get(key);
		if (t == null) {
			t = new TabInfo();
			tabs.put(key, t);
			children.get(ROOT).add(Item.tab(key));
			pruneKnownTabs();
			fire(true, ROOT);
		}
		return t;
	}

	private void pruneKnownTabs() {
		if (tabs.size() <= MAX_KNOWN_TABS) {
			return;
		}
		recording = false;
		try {
			for (String key : new ArrayList<>(tabs.keySet())) {
				TabInfo t = tabs.get(key);
				if (tabs.size() <= MAX_KNOWN_TABS) {
					break;
				}
				if (ROOT.equals(t.container) && !t.pinned && t.alias == null && !t.archived && !t.closed) {
					forgetTab(key);
				}
			}
		} finally {
			recording = true;
		}
	}

	/** Forgets a tab entirely (file deleted, or housekeeping). */
	public void forgetTab(String key) {
		TabInfo t = tabs.remove(key);
		if (t != null) {
			children.get(t.container).remove(Item.tab(key));
			fire(true, t.container);
		}
	}

	public void setAlias(String key, String alias) {
		TabInfo t = ensureTab(key);
		String clean = alias == null ? null : cleanName(alias);
		if (clean != null && clean.isEmpty()) {
			clean = null;
		}
		if (Objects.equals(t.alias, clean)) {
			return;
		}
		checkpoint("Rename script");
		t.alias = clean;
		fire(false, t.container);
	}

	/** UI state like expansion: not undoable. */
	public void setClosed(String key, boolean closed) {
		TabInfo t = tabs.get(key);
		if (t != null && t.closed != closed) {
			t.closed = closed;
			t.live = !closed; // an editor is open again, or the script was closed on purpose
			fire(true, t.container);
		}
	}

	/** An editor of the script is open now; saved so a restart without that editor keeps a row for it. */
	public void setLive(String key, boolean live) {
		TabInfo t = tabs.get(key);
		if (t != null && t.live != live) {
			t.live = live;
			fire(false, t.container);
		}
	}

	public void setPinned(String key, boolean pinned) {
		TabInfo t = ensureTab(key);
		if (t.pinned != pinned) {
			t.pinned = pinned;
			fire(false, t.container);
		}
	}

	/**
	 * An editor's identity changed (file renamed or moved): carry folder, order,
	 * alias and pin over to the new key.
	 */
	public void renameTabKey(String oldKey, String newKey) {
		if (oldKey.equals(newKey)) {
			return;
		}
		if (tabs.get(oldKey) == null) {
			ensureTab(newKey);
			return;
		}
		renameTabKeys(Map.of(oldKey, newKey));
	}

	/** The same for many files at once (a folder was moved): one pass and one change notification. */
	public void renameTabKeys(Map<String, String> renames) {
		Set<String> touched = new LinkedHashSet<>();
		Map<String, String> applied = new LinkedHashMap<>();
		renames.forEach((oldKey, newKey) -> {
			TabInfo t = tabs.get(oldKey);
			if (t == null || oldKey.equals(newKey)) {
				return;
			}
			TabInfo existing = tabs.get(newKey);
			if (existing != null) { // a stale entry for the new name: the live one wins
				children.get(existing.container).remove(Item.tab(newKey));
				tabs.remove(newKey);
			}
			List<Item> list = children.get(t.container);
			list.set(list.indexOf(Item.tab(oldKey)), Item.tab(newKey));
			applied.put(oldKey, newKey);
			touched.add(t.container);
		});
		if (applied.isEmpty()) {
			return;
		}
		Map<String, TabInfo> rebuilt = new LinkedHashMap<>();
		tabs.forEach((key, info) -> rebuilt.put(applied.getOrDefault(key, key), info));
		tabs.clear();
		tabs.putAll(rebuilt);
		fire(true, touched.toArray(String[]::new));
	}

	// ------------------------------------------------------------------ move

	/** Why a move would be rejected, or null when it is valid. */
	public String moveProblem(Collection<Item> items, String targetContainer) {
		if (items.isEmpty()) {
			return "Nothing to move";
		}
		if (!hasFolder(targetContainer)) {
			return "Unknown target folder";
		}
		for (Item item : items) {
			if (item.kind() == Kind.FOLDER) {
				if (!folders.containsKey(item.id())) {
					return "Unknown folder";
				}
				if (isDescendant(targetContainer, item.id())) {
					return "A folder cannot be moved into itself or its subfolders";
				}
			}
		}
		return null;
	}

	/**
	 * Moves items (in the given order) into a container at {@code index}
	 * (clamped; negative = end). Index refers to the list as it is before the
	 * move. Invalid moves change nothing and return false.
	 */
	/** Files an item where it belongs on arrival (a new console in the active project); not an undo step of the user's. */
	public boolean placeQuietly(List<Item> items, String targetContainer) {
		boolean was = recording;
		recording = false;
		try {
			return move(items, targetContainer, -1);
		} finally {
			recording = was;
		}
	}

	public boolean move(List<Item> items, String targetContainer, int index) {
		List<Item> distinct = new ArrayList<>(new LinkedHashSet<>(items));
		if (moveProblem(distinct, targetContainer) != null) {
			return false;
		}
		for (Item item : distinct) { // register unknown tabs lazily
			if (item.kind() == Kind.TAB && !tabs.containsKey(item.id())) {
				TabInfo t = new TabInfo();
				tabs.put(item.id(), t);
				children.get(ROOT).add(item);
			}
		}
		List<Item> target = children.get(targetContainer);
		int at = index < 0 || index > target.size() ? target.size() : index;
		// Account for removals that happen before the insertion point.
		int shift = 0;
		for (int i = 0; i < at; i++) {
			if (distinct.contains(target.get(i))) {
				shift++;
			}
		}
		Set<String> affected = new LinkedHashSet<>();
		checkpoint("Move");
		for (Item item : distinct) {
			String from = containerOf(item);
			affected.add(from);
			children.get(from).remove(item);
		}
		int insertAt = Math.min(at - shift, target.size());
		for (Item item : distinct) {
			target.add(insertAt++, item);
			if (item.kind() == Kind.FOLDER) {
				folders.get(item.id()).parent = targetContainer;
			} else {
				tabs.get(item.id()).container = targetContainer;
			}
		}
		affected.add(targetContainer);
		fire(true, affected.toArray(new String[0]));
		return true;
	}

	// ------------------------------------------------------------------ undo

	private void checkpoint(String label) {
		if (!recording) {
			return;
		}
		undo.push(WorkspaceStore.toBytes(this, true));
		undoLabels.push(label);
		redo.clear();
		while (undo.size() > UNDO_LIMIT) {
			undo.removeLast();
			undoLabels.removeLast();
		}
	}

	public String undoLabel() {
		return undoLabels.peek();
	}

	public boolean canUndo() {
		return !undo.isEmpty();
	}

	public boolean canRedo() {
		return !redo.isEmpty();
	}

	public boolean undo() {
		if (undo.isEmpty()) {
			return false;
		}
		redo.push(WorkspaceStore.toBytes(this, true));
		restoreFrom(undo.pop());
		undoLabels.pop();
		return true;
	}

	public boolean redo() {
		if (redo.isEmpty()) {
			return false;
		}
		undo.push(WorkspaceStore.toBytes(this, true));
		undoLabels.push("Redo");
		restoreFrom(redo.pop());
		return true;
	}

	private void restoreFrom(byte[] snapshot) {
		boolean was = recording;
		recording = false;
		Set<String> closedNow = new HashSet<>(); // closed rows follow the editors, not the undo history
		tabs.forEach((k, t) -> {
			if (t.closed) {
				closedNow.add(k);
			}
		});
		Map<String, Boolean> liveNow = new HashMap<>(); // "an editor is open" follows the editors too
		tabs.forEach((k, t) -> liveNow.put(k, t.live));
		try {
			WorkspaceStore.fromBytes(snapshot, this);
			tabs.forEach((k, t) -> {
				t.closed = closedNow.contains(k);
				Boolean live = liveNow.get(k); // a tab that is not in the model now keeps what the snapshot says
				if (live != null) {
					t.live = live;
				}
			});
		} finally {
			recording = was;
		}
		fire(true, ROOT);
	}

	// ---------------------------------------------------- bulk (store only)

	void clear() {
		folders.clear();
		tabs.clear();
		children.clear();
		children.put(ROOT, new ArrayList<>());
	}

	/** Adds a folder while loading; parent must already exist. */
	void loadFolder(String id, String parent, String name, String color, boolean expanded) {
		loadFolder(id, parent, name, color, expanded, false);
	}

	void loadFolder(String id, String parent, String name, String color, boolean expanded, boolean archived) {
		Folder f = new Folder(id, name);
		f.archived = archived;
		f.parent = parent;
		f.color = color;
		f.expanded = expanded;
		folders.put(id, f);
		children.put(id, new ArrayList<>());
		children.get(parent).add(Item.folder(id));
	}

	void loadTab(String key, String container, String alias, boolean pinned) {
		loadTab(key, container, alias, pinned, false);
	}

	void loadTab(String key, String container, String alias, boolean pinned, boolean archived) {
		loadTab(key, container, alias, pinned, archived, false);
	}

	void loadTab(String key, String container, String alias, boolean pinned, boolean archived, boolean closed) {
		loadTab(key, container, alias, pinned, archived, closed, false);
	}

	void loadTab(String key, String container, String alias, boolean pinned, boolean archived, boolean closed,
			boolean live) {
		if (tabs.containsKey(key)) {
			return; // duplicate key in a damaged file: first wins
		}
		TabInfo t = new TabInfo();
		t.alias = alias;
		t.pinned = pinned;
		t.archived = archived;
		t.closed = closed;
		t.live = live;
		t.container = container;
		tabs.put(key, t);
		children.get(container).add(Item.tab(key));
	}

	/** Result of integrity checks after loading; throws if the state is unusable. */
	void validate() {
		for (Folder f : folders.values()) {
			if (!hasFolder(f.parent) || isDescendant(f.parent, f.id)) {
				throw new IllegalStateException("Folder cycle or orphan: " + f.id);
			}
		}
	}
}
