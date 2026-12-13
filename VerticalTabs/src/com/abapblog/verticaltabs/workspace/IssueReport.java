package com.abapblog.verticaltabs.workspace;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Builds the text of a bug report. Pure Java so that the privacy rules are unit tested. Only versions, the environment and
 * anonymised log excerpts go in: log messages are dropped (they can carry SQL, connection or file names), exception lines
 * keep the class name only, and anything that looks like a path, URL, address, secret or quoted text is replaced.
 */
public final class IssueReport {
	private static final Pattern HOME_PATH = Pattern.compile("(?i)(/Users/|/home/|[A-Z]:\\\\Users\\\\)[^/\\\\\\s]+");
	private static final Pattern JDBC = Pattern.compile("(?i)jdbc:[^\\s'\"]+");
	private static final Pattern URL = Pattern.compile("(?i)\\b[a-z][a-z0-9+.-]*://[^\\s'\"]+");
	private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");
	private static final Pattern IPV4 = Pattern.compile("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b");
	private static final Pattern SECRET = Pattern.compile("(?i)\\b(password|passwd|pwd|token|secret|api[_-]?key|authorization)\\b\\s*[=:]\\s*\\S+");
	private static final Pattern TOKEN = Pattern.compile("\\b[A-Za-z0-9+/_-]{24,}={0,2}");
	private static final Pattern QUOTED = Pattern.compile("'[^'\\r\\n]*'|\"[^\"\\r\\n]*\"");

	private static final Pattern FRAME = Pattern.compile("at [\\w.$/<>]+\\([\\w.$<>]+(:\\d+)?\\)");
	private static final Pattern ELISION = Pattern.compile("\\.\\.\\. \\d+ (more|common frames omitted)");
	private static final Pattern EXCEPTION = Pattern.compile("(Caused by: )?[\\w.$]+(Exception|Error|Throwable)(:.*)?");

	private IssueReport() {
	}

	/** Replaces everything in a free-form line that could identify a person, a server or data. */
	public static String sanitize(String text, String... knownUserNames) {
		if (text == null) {
			return "";
		}
		String s = JDBC.matcher(text).replaceAll("<jdbc-url>");
		s = URL.matcher(s).replaceAll("<url>");
		s = HOME_PATH.matcher(s).replaceAll("$1<user>");
		s = EMAIL.matcher(s).replaceAll("<email>");
		s = SECRET.matcher(s).replaceAll("$1=<redacted>");
		s = IPV4.matcher(s).replaceAll("<ip>");
		s = QUOTED.matcher(s).replaceAll("<text>");
		s = TOKEN.matcher(s).replaceAll(m -> m.group().indexOf('.') >= 0 ? m.group() : "<token>");
		for (String name : knownUserNames) {
			if (name != null && name.length() > 2) {
				s = s.replace(name, "<user>");
			}
		}
		return s;
	}

	/**
	 * Reduces an Eclipse {@code .log} to the entries whose text mentions one of the given bundle ids. Per entry: the header
	 * (bundle, severity, time), exception class names and stack frames. The message text is never kept.
	 */
	public static String logExcerpt(String log, List<String> bundleIds, int maxEntries) {
		if (log == null || log.isEmpty()) {
			return "";
		}
		List<String> entries = new ArrayList<>();
		StringBuilder current = null;
		for (String line : log.split("\\R")) {
			if (line.startsWith("!ENTRY ")) {
				if (current != null) {
					entries.add(current.toString());
				}
				current = new StringBuilder();
			}
			if (current != null) {
				current.append(line).append('\n');
			}
		}
		if (current != null) {
			entries.add(current.toString());
		}
		List<String> kept = new ArrayList<>();
		for (String entry : entries) {
			if (bundleIds.stream().noneMatch(entry::contains)) {
				continue;
			}
			StringBuilder out = new StringBuilder();
			boolean inStack = false;
			for (String line : entry.split("\n")) {
				String t = line.strip();
				if (t.startsWith("!ENTRY ") || t.startsWith("!SUBENTRY ")) {
					inStack = false;
					out.append(sanitize(t)).append('\n');
				} else if (t.startsWith("!STACK")) {
					inStack = true;
					out.append(sanitize(t)).append('\n');
				} else if (t.startsWith("!")) {
					inStack = false; // !MESSAGE and anything else: free text, dropped
				} else if (inStack && FRAME.matcher(t).matches()) {
					out.append("  ").append(t).append('\n');
				} else if (inStack && ELISION.matcher(t).matches()) {
					out.append("  ").append(t).append('\n');
				} else if (inStack && EXCEPTION.matcher(t).matches()) {
					out.append(t.replaceAll("^((Caused by: )?[\\w.$]+):.*$", "$1")).append('\n');
				}
			}
			kept.add(out.toString());
		}
		int from = Math.max(0, kept.size() - maxEntries);
		StringBuilder b = new StringBuilder();
		for (String e : kept.subList(from, kept.size())) {
			b.append(e);
		}
		return b.toString().stripTrailing();
	}

	/** Markdown body of the issue. {@code description} is what the user will type, {@code environment} the label/value rows. */
	public static String body(List<String[]> environment, String logExcerpt) {
		StringBuilder b = new StringBuilder();
		b.append("## What happened\n\n<!-- Describe what you did and what you expected. -->\n\n");
		b.append("## Environment\n\n");
		for (String[] row : environment) {
			b.append("- ").append(row[0]).append(": ").append(row[1]).append('\n');
		}
		b.append("\n## Log excerpt (messages removed)\n\n");
		if (logExcerpt == null || logExcerpt.isBlank()) {
			b.append("_No related errors in the DBeaver log._\n");
		} else {
			b.append("```\n").append(logExcerpt).append("\n```\n");
		}
		b.append("\n_Generated by Report issue. No SQL, connection names, paths or data are included; review before sending._\n");
		return b.toString();
	}

	/** GitHub new-issue URL; the body is cut to fit browsers and servers (the full text goes to the clipboard). */
	public static String issueUrl(String repoUrl, String title, String body, int maxBody) {
		String b = body.length() > maxBody ? body.substring(0, maxBody) + "\n\n_(truncated; full report is on the clipboard, paste it here)_" : body;
		return repoUrl + "/issues/new?labels=bug&title=" + enc(title) + "&body=" + enc(b);
	}

	private static String enc(String s) {
		return java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
	}
}
