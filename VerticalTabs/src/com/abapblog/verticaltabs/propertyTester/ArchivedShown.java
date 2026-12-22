package com.abapblog.verticaltabs.propertyTester;

import org.eclipse.core.expressions.PropertyTester;

import com.abapblog.verticaltabs.tree.filters.ArchiveFilter;

/** True while "Show archived" is on: only then can the panel hold an item that Unarchive applies to. */
public class ArchivedShown extends PropertyTester {
	@Override
	public boolean test(Object receiver, String property, Object[] args, Object expectedValue) {
		return ArchiveFilter.isShowArchived() == (expectedValue == null || Boolean.TRUE.equals(expectedValue));
	}
}
