package com.abapblog.verticaltabs.workspace;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * In-memory search over script name, alias, folder path, connection and SQL
 * text. Case-insensitive substring match; several words must all match (in any
 * field). Pure Java. SQL text is kept lowercase, only in memory, never logged.
 */
public final class SearchIndex {
	/** Longest document that is indexed completely; the rest is ignored. */
	public static final int MAX_INDEXED_CHARS = 2_000_000;
	private static final int MAX_SQL_HITS = 20;

	public enum Field {
		NAME, FOLDER, CONNECTION, SQL
	}

	/** Half-open character range inside a field. */
	public record Range(int start, int end) {
	}

	public record Match(String key, Map<Field, List<Range>> ranges, int firstSqlLine, String snippet, boolean truncated) {
		public boolean matched(Field f) {
			return ranges.containsKey(f);
		}
	}

	private static final class Entry {
		String name = "";
		String connection = "";
		String sqlLower = "";
		String sqlOriginal = "";
		boolean truncated;
	}

	private final Map<String, Entry> entries = new HashMap<>();

	public void put(String key, String displayName, String connection) {
		Entry e = entries.computeIfAbsent(key, k -> new Entry());
		e.name = displayName == null ? "" : displayName;
		e.connection = connection == null ? "" : connection;
	}

	public void putText(String key, CharSequence text) {
		Entry e = entries.computeIfAbsent(key, k -> new Entry());
		int len = Math.min(text.length(), MAX_INDEXED_CHARS);
		e.truncated = text.length() > len;
		e.sqlOriginal = text.subSequence(0, len).toString();
		e.sqlLower = lower(e.sqlOriginal);
	}

	public boolean hasText(String key) {
		Entry e = entries.get(key);
		return e != null && e.sqlLower != null && !e.sqlLower.isEmpty();
	}

	public void remove(String key) {
		entries.remove(key);
	}

	public void rename(String oldKey, String newKey) {
		Entry e = entries.remove(oldKey);
		if (e != null) {
			entries.put(newKey, e);
		}
	}

	public int size() {
		return entries.size();
	}

	/** Lowercase that never changes the length, so match offsets stay valid in the original. */
	public static String lower(String s) {
		String l = s.toLowerCase(Locale.ROOT);
		return l.length() == s.length() ? l : lowerKeepingLength(s);
	}

	private static String lowerKeepingLength(String s) {
		StringBuilder b = new StringBuilder(s.length());
		for (int i = 0; i < s.length(); i++) {
			b.append(Character.toLowerCase(s.charAt(i)));
		}
		return b.toString();
	}

	/**
	 * @param query    user text; blank returns no matches
	 * @param label    display name incl. alias, per key (may differ from the indexed name)
	 * @param folderOf folder path string per key, or empty
	 */
	public List<Match> search(String query, Function<String, String> label, Function<String, String> folderOf) {
		List<String> terms = terms(query);
		List<Match> result = new ArrayList<>();
		if (terms.isEmpty()) {
			return result;
		}
		for (Map.Entry<String, Entry> en : entries.entrySet()) {
			Match m = match(en.getKey(), en.getValue(), terms, label.apply(en.getKey()), folderOf.apply(en.getKey()));
			if (m != null) {
				result.add(m);
			}
		}
		return result;
	}

	public static List<String> terms(String query) {
		List<String> terms = new ArrayList<>();
		if (query != null) {
			for (String t : query.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
				if (!t.isEmpty()) {
					terms.add(t);
				}
			}
		}
		return terms;
	}

	private Match match(String key, Entry e, List<String> terms, String label, String folder) {
		Map<Field, List<Range>> ranges = new HashMap<>();
		String nameL = lower(label);
		String folderL = folder == null ? "" : lower(folder);
		String connL = lower(e.connection);
		int firstSql = Integer.MAX_VALUE;
		for (String term : terms) {
			boolean found = false;
			found |= collect(ranges, Field.NAME, nameL, term, 50);
			found |= collect(ranges, Field.FOLDER, folderL, term, 50);
			found |= collect(ranges, Field.CONNECTION, connL, term, 50);
			int before = ranges.getOrDefault(Field.SQL, List.of()).size();
			found |= collect(ranges, Field.SQL, e.sqlLower, term, MAX_SQL_HITS);
			List<Range> sql = ranges.get(Field.SQL);
			if (sql != null && sql.size() > before) {
				firstSql = Math.min(firstSql, sql.get(before).start());
			}
			if (!found) {
				return null;
			}
		}
		int line = -1;
		String snippet = "";
		if (firstSql != Integer.MAX_VALUE) {
			line = lineOf(e.sqlOriginal, firstSql);
			snippet = lineAt(e.sqlOriginal, firstSql);
		}
		return new Match(key, ranges, line, snippet, e.truncated && ranges.containsKey(Field.SQL));
	}

	private static boolean collect(Map<Field, List<Range>> ranges, Field f, String haystack, String term, int max) {
		boolean any = false;
		int from = 0;
		int n = 0;
		while (n < max) {
			int i = haystack.indexOf(term, from);
			if (i < 0) {
				break;
			}
			ranges.computeIfAbsent(f, k -> new ArrayList<>()).add(new Range(i, i + term.length()));
			any = true;
			from = i + term.length();
			n++;
		}
		return any;
	}

	/** 1-based line number of a character offset. */
	static int lineOf(String text, int offset) {
		int line = 1;
		for (int i = 0; i < offset && i < text.length(); i++) {
			if (text.charAt(i) == '\n') {
				line++;
			}
		}
		return line;
	}

	/** The trimmed line containing {@code offset}, shortened to a readable length. */
	static String lineAt(String text, int offset) {
		int start = text.lastIndexOf('\n', offset - 1) + 1;
		int end = text.indexOf('\n', offset);
		if (end < 0) {
			end = text.length();
		}
		String line = text.substring(start, end).strip();
		return line.length() > 90 ? line.substring(0, 90) + "…" : line;
	}
}
