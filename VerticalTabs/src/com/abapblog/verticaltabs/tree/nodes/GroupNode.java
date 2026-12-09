package com.abapblog.verticaltabs.tree.nodes;

import org.eclipse.swt.graphics.Image;

/** A virtual folder. Its identity and content live in the WorkspaceModel; this is only the tree's view of it. */
public class GroupNode extends TreeNode implements Comparable<GroupNode> {
	private final String folderId;
	private String color;

	public GroupNode(String folderId, String title, Image image) {
		super(title, image, title);
		this.folderId = folderId;
	}

	public String getFolderId() {
		return folderId;
	}

	/** "#RRGGBB" or null. */
	public String getColor() {
		return color;
	}

	public void setColor(String color) {
		this.color = color;
	}

	@Override
	public NodeType getNodeType() {
		return NodeType.GROUP;
	}

	@Override
	public boolean isOpenable() {
		return false;
	}

	@Override
	public boolean isExpandable() {
		return true;
	}

	@Override
	public <T> T getAdapter(Class<T> adapter) {
		return null;
	}

	@Override
	public boolean isPinable() {
		return false;
	}

	@Override
	public String getTooltip() {
		return super.getTitle();
	}

	@Override
	public void setTitle(String title) {
		super.setTitle(title);
		super.setTooltip(title);
	}

	@Override
	public int compareTo(GroupNode o) {
		if (o == null)
			return 0;
		return getSortIndex().compareTo(o.getSortIndex());
	}

}
