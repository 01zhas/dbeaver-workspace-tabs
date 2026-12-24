package com.abapblog.verticaltabs.workspace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A folder renamed or a file moved outside DBeaver reaches the workspace as removed plus added files. This pairs them
 * again: a removed {@code a/b/x.sql} and an added {@code a2/b/x.sql} of the same batch are the same script when their
 * names and the folder names below the changed part match. Ambiguous matches are left unpaired.
 */
public final class RenamePairing {
	private RenamePairing() {
	}

	/** Paths use "/" and are the full workspace paths. Returns removed path -> added path. */
	public static Map<String, String> pair(List<String> removed, List<String> added) {
		Map<String, String> result = new LinkedHashMap<>();
		Set<String> taken = new LinkedHashSet<>();
		for (String r : removed) {
			String best = null;
			int bestScore = -1;
			boolean tie = false;
			for (String a : added) {
				if (taken.contains(a)) {
					continue;
				}
				int s = score(r, a);
				if (s > bestScore) {
					best = a;
					bestScore = s;
					tie = false;
				} else if (s == bestScore && s >= 0) {
					tie = true;
				}
			}
			if (best != null && bestScore >= 0 && !tie) {
				result.put(r, best);
				taken.add(best);
			}
		}
		return result;
	}

	/** Number of equal trailing segments, or -1 when the file names differ or nothing changed. */
	static int score(String removed, String added) {
		if (removed.equals(added)) {
			return -1;
		}
		String[] r = removed.split("/"), a = added.split("/");
		if (!r[r.length - 1].equals(a[a.length - 1])) {
			return -1;
		}
		int n = 0;
		while (n < r.length && n < a.length && r[r.length - 1 - n].equals(a[a.length - 1 - n])) {
			n++;
		}
		return n;
	}

}
