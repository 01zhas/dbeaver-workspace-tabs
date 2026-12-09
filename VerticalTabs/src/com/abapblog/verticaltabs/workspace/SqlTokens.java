package com.abapblog.verticaltabs.workspace;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Tiny SQL scanner for preview highlighting. Purely lexical: it never parses,
 * never asks a database or DBeaver's SQL model for anything, so showing a preview
 * cannot trigger metadata reads.
 */
public final class SqlTokens {
	public enum Kind {
		KEYWORD, STRING, COMMENT, NUMBER
	}

	public record Span(int start, int end, Kind kind) {
	}

	private static final Set<String> KEYWORDS = Set.of("select", "from", "where", "and", "or", "not", "in", "is", "null", "as",
			"join", "inner", "left", "right", "full", "outer", "cross", "on", "using", "group", "by", "order", "having", "limit",
			"offset", "union", "all", "distinct", "insert", "into", "values", "update", "set", "delete", "create", "alter", "drop",
			"table", "view", "index", "schema", "database", "with", "case", "when", "then", "else", "end", "exists", "between",
			"like", "ilike", "asc", "desc", "primary", "key", "foreign", "references", "constraint", "default", "begin",
			"commit", "rollback", "grant", "revoke", "truncate", "explain", "analyze", "over", "partition", "window", "returning",
			"if", "replace", "temporary", "temp", "true", "false", "cast", "interval", "fetch", "first", "next", "rows", "only");

	private SqlTokens() {
	}

	public static List<Span> scan(CharSequence s) {
		List<Span> spans = new ArrayList<>();
		int n = s.length();
		int i = 0;
		while (i < n) {
			char c = s.charAt(i);
			if (c == '-' && i + 1 < n && s.charAt(i + 1) == '-') {
				int e = i;
				while (e < n && s.charAt(e) != '\n') {
					e++;
				}
				spans.add(new Span(i, e, Kind.COMMENT));
				i = e;
			} else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
				int e = i + 2;
				while (e + 1 < n && !(s.charAt(e) == '*' && s.charAt(e + 1) == '/')) {
					e++;
				}
				e = Math.min(n, e + 2);
				spans.add(new Span(i, e, Kind.COMMENT));
				i = e;
			} else if (c == '\'' || c == '"' || c == '`') {
				int e = i + 1;
				while (e < n) {
					if (s.charAt(e) == c) {
						if (e + 1 < n && s.charAt(e + 1) == c) { // doubled quote escapes itself
							e += 2;
							continue;
						}
						e++;
						break;
					}
					e++;
				}
				spans.add(new Span(i, Math.min(e, n), Kind.STRING));
				i = Math.min(e, n);
			} else if (Character.isDigit(c)) {
				int e = i;
				while (e < n && (Character.isDigit(s.charAt(e)) || s.charAt(e) == '.')) {
					e++;
				}
				spans.add(new Span(i, e, Kind.NUMBER));
				i = e;
			} else if (Character.isLetter(c) || c == '_') {
				int e = i;
				while (e < n && (Character.isLetterOrDigit(s.charAt(e)) || s.charAt(e) == '_' || s.charAt(e) == '$')) {
					e++;
				}
				if (KEYWORDS.contains(s.subSequence(i, e).toString().toLowerCase(Locale.ROOT))) {
					spans.add(new Span(i, e, Kind.KEYWORD));
				}
				i = e;
			} else {
				i++;
			}
		}
		return spans;
	}
}
