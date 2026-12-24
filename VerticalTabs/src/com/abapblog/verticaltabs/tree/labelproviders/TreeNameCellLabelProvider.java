package com.abapblog.verticaltabs.tree.labelproviders;

import java.util.List;

import org.eclipse.jface.viewers.StyledCellLabelProvider;
import org.eclipse.jface.viewers.StyledString;
import org.eclipse.jface.viewers.StyledString.Styler;
import org.eclipse.jface.viewers.ViewerCell;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.graphics.TextStyle;

import com.abapblog.verticaltabs.icons.Icons;
import com.abapblog.verticaltabs.tree.Columns;
import com.abapblog.verticaltabs.tree.TreeContentProvider;
import com.abapblog.verticaltabs.tree.nodes.GroupNode;
import com.abapblog.verticaltabs.tree.nodes.INodeWithDescription;
import com.abapblog.verticaltabs.tree.nodes.ITreeNode;
import com.abapblog.verticaltabs.tree.nodes.ProjectNode;
import com.abapblog.verticaltabs.tree.nodes.TabNode;
import com.abapblog.verticaltabs.workspace.SearchIndex.Field;
import com.abapblog.verticaltabs.workspace.SearchIndex.Match;
import com.abapblog.verticaltabs.workspace.SearchIndex.Range;
import com.abapblog.verticaltabs.workspace.NewScript;
import com.abapblog.verticaltabs.workspace.WorkspaceModel;
import com.abapblog.verticaltabs.workspace.WorkspaceService;

public class TreeNameCellLabelProvider extends StyledCellLabelProvider {

	/** Marks matched fragments; background adapts to light and dark themes. */
	private static final Styler MATCH = new Styler() {
		@Override
		public void applyStyles(TextStyle ts) {
			Display d = Display.getDefault();
			RGB bg = d.getSystemColor(SWT.COLOR_LIST_BACKGROUND).getRGB();
			boolean dark = (0.299 * bg.red + 0.587 * bg.green + 0.114 * bg.blue) < 128;
			ts.background = matchColor(d, dark ? new RGB(110, 90, 20) : new RGB(255, 224, 138));
			ts.font = null;
		}
	};
	private static Color light, dark;

	private static Color matchColor(Display d, RGB rgb) {
		if (rgb.red == 255) {
			return light == null || light.isDisposed() ? (light = new Color(d, rgb)) : light;
		}
		return dark == null || dark.isDisposed() ? (dark = new Color(d, rgb)) : dark;
	}

	public TreeNameCellLabelProvider() {
	}

	@Override
	public void update(ViewerCell cell) {
		Object element = cell.getElement();
		if (element instanceof ITreeNode) {
			ITreeNode node = (ITreeNode) element;
			String title = node.getTitle();
			StyledString styledString = new StyledString(title);
			highlight(node, title, styledString);
			addCounters(node, styledString);
			addSqlHit(node, styledString);
			addSplitInfo(node, styledString);
			addArchived(node, styledString);
			addDescription(node, styledString);
			cell.setText(styledString.toString());
			cell.setStyleRanges(styledString.getStyleRanges());
			try {
				cell.setImage(imageOf(node));
			} catch (Exception e) {
				System.out.println(e.getLocalizedMessage());
			}
		}

		super.update(cell);

	}

	private static org.eclipse.swt.graphics.Image imageOf(ITreeNode node) {
		if (node instanceof GroupNode g) {
			WorkspaceModel m = WorkspaceService.get().model();
			if (m.hasFolder(g.getFolderId()) && WorkspaceModel.ROOT.equals(m.folder(g.getFolderId()).parent())) {
				String name = m.folder(g.getFolderId()).name();
				return Icons.getProject(name, Icons.projectColor(name, g.getColor()),
						g.getFolderId().equals(NewScript.activeFolder()));
			}
			if (g.getColor() != null) {
				return Icons.getColoredFolder(g.getColor());
			}
		}
		return node.getImage();
	}

	/** Underlines what the search matched in the title. */
	private void highlight(ITreeNode node, String title, StyledString out) {
		WorkspaceService ws = WorkspaceService.get();
		if (!ws.isSearching()) {
			return;
		}
		if (node instanceof TabNode t) {
			Match m = ws.matchFor(t.getKey());
			List<Range> ranges = m == null ? null : m.ranges().get(Field.NAME);
			int shift = title.startsWith("*") ? 1 : 0;
			if (ranges != null) {
				for (Range r : ranges) {
					int s = r.start() + shift, e = Math.min(r.end() + shift, title.length());
					if (s < e) {
						out.setStyle(s, e - s, MATCH);
					}
				}
			}
		} else if (node instanceof GroupNode) {
			String lower = com.abapblog.verticaltabs.workspace.SearchIndex.lower(title);
			for (String term : com.abapblog.verticaltabs.workspace.SearchIndex.terms(ws.query())) {
				int i = lower.indexOf(term);
				if (i >= 0) {
					out.setStyle(i, term.length(), MATCH);
				}
			}
		}
	}

	private void addSqlHit(ITreeNode node, StyledString out) {
		WorkspaceService ws = WorkspaceService.get();
		if (!ws.isSearching() || !(node instanceof TabNode t)) {
			return;
		}
		Match m = ws.matchFor(t.getKey());
		if (m != null && m.matched(Field.SQL) && m.firstSqlLine() > 0) {
			out.append("   line " + m.firstSqlLine() + ": " + m.snippet() + (m.truncated() ? " (partial)" : ""),
					StyledString.QUALIFIER_STYLER);
		}
	}

	/** Only visible while "Show archived" is on. */
	private void addArchived(ITreeNode node, StyledString out) {
		WorkspaceModel model = WorkspaceService.get().model();
		boolean archived = node instanceof GroupNode g && model.isArchived(WorkspaceModel.Item.folder(g.getFolderId()))
				|| node instanceof TabNode t && model.isArchived(WorkspaceModel.Item.tab(t.getKey()))
				|| node instanceof com.abapblog.verticaltabs.tree.nodes.ClosedTabNode c
						&& model.isArchived(WorkspaceModel.Item.tab(c.getKey()));
		if (archived) {
			out.append("  archived", StyledString.QUALIFIER_STYLER);
		}
		if (node instanceof GroupNode g && g.getFolderId().equals(NewScript.activeFolder())
				&& model.hasFolder(g.getFolderId()) && WorkspaceModel.ROOT.equals(model.folder(g.getFolderId()).parent())) {
			out.append("  active", StyledString.COUNTER_STYLER);
		}
		if (node instanceof com.abapblog.verticaltabs.tree.nodes.ClosedTabNode) {
			out.append("  closed", StyledString.QUALIFIER_STYLER);
		}
	}

	private void addSplitInfo(ITreeNode node, StyledString styledString) {
		if (node instanceof TabNode) {
			TabNode tn = (TabNode) node;
			if (!tn.getSplitTag().equals(""))
				styledString.append(" (" + tn.getSplitTagDisplayName() + ")", StyledString.QUALIFIER_STYLER);
		}
	}

	private void addCounters(ITreeNode node, StyledString styledString) {
		if (node instanceof GroupNode g) {
			styledString.append(" (" + TreeContentProvider.countTabs(g) + ")", StyledString.DECORATIONS_STYLER);
		} else if (node instanceof ProjectNode) {
			styledString.append(" (" + node.getChildren().length + ")", StyledString.DECORATIONS_STYLER);
		}
	}

	private void addDescription(ITreeNode node, StyledString styledString) {
		if (node instanceof INodeWithDescription && Columns.isNameDescriptionVisible()) {
			INodeWithDescription tn = (INodeWithDescription) node;
			if (!tn.getObjectDescription().equals("")) {
				Styler styler = new ItalicStyler();
				styledString.append(" " + tn.getObjectDescription(), styler);
			}
		}
	}

	@Override
	public String getToolTipText(Object element) {
		if (element instanceof TabNode) {
			// the SQL preview popup replaces the default tooltip for scripts
			return null;
		}
		if (element instanceof ITreeNode) {
			ITreeNode node = (ITreeNode) element;
			return node.getTooltip();
		}
		return "";
	}

}
