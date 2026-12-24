package com.abapblog.verticaltabs.icons;

import java.net.URL;

import org.eclipse.core.runtime.FileLocator;
import org.eclipse.core.runtime.Path;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.jface.resource.ImageRegistry;
import org.eclipse.swt.graphics.Image;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

public class Icons {
	public static final String ICON_PROJECT = "project_open.gif";
	public static final String ICON_FOLDER_OPEN = "folder_open.gif";
	public static final String ICON_FOLDER_CLOSED = "folder_closed.gif";
	public static final String ICON_CLOSE_TAB = "notification-close.png";
	public static final String ICON_PIN_TAB = "pin_view.png";
	private static final ImageRegistry registry = new ImageRegistry();

	public static Image getIcon(String iconName) {
		return registry.get(iconName);
	}

	public Icons() {
		if (isRegistryEmpty()) {
			registerIcons();
		}
	}

	/** Folder icon tinted with "#RRGGBB"; created once per colour, owned (and disposed) by the registry. */
	public static Image getColoredFolder(String hex) {
		String key = "folder:" + hex;
		Image img = registry.get(key);
		if (img == null) {
			org.eclipse.swt.widgets.Display d = org.eclipse.swt.widgets.Display.getDefault();
			org.eclipse.swt.graphics.Color c = new org.eclipse.swt.graphics.Color(d, Integer.parseInt(hex.substring(1, 3), 16),
					Integer.parseInt(hex.substring(3, 5), 16), Integer.parseInt(hex.substring(5, 7), 16));
			img = new Image(d, 16, 16);
			org.eclipse.swt.graphics.GC gc = new org.eclipse.swt.graphics.GC(img);
			gc.setAdvanced(true);
			gc.setAntialias(org.eclipse.swt.SWT.ON);
			gc.setBackground(c);
			gc.fillRoundRectangle(1, 3, 14, 11, 3, 3);
			gc.fillRoundRectangle(1, 1, 7, 5, 2, 2);
			gc.dispose();
			c.dispose();
			registry.put(key, img);
		}
		return img;
	}

	private static final String[] PALETTE = { "#3B82F6", "#10B981", "#F59E0B", "#8B5CF6", "#EC4899", "#14B8A6", "#EF4444",
			"#6366F1" };

	/** The tile colour of a project: its folder colour, else one picked from its name (stable). */
	public static String projectColor(String name, String folderColor) {
		return folderColor != null ? folderColor : PALETTE[Math.floorMod(name.toLowerCase().hashCode(), PALETTE.length)];
	}

	/** Project icon: a rounded tile in the project colour with its first letter; a green dot marks the active one. */
	public static Image getProject(String name, String hex, boolean active) {
		String letter = name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase();
		String key = "project:" + letter + hex + active;
		Image img = registry.get(key);
		if (img == null) {
			org.eclipse.swt.widgets.Display d = org.eclipse.swt.widgets.Display.getDefault();
			org.eclipse.swt.graphics.Color c = new org.eclipse.swt.graphics.Color(d, Integer.parseInt(hex.substring(1, 3), 16),
					Integer.parseInt(hex.substring(3, 5), 16), Integer.parseInt(hex.substring(5, 7), 16));
			org.eclipse.swt.graphics.Color white = new org.eclipse.swt.graphics.Color(d, 255, 255, 255);
			org.eclipse.swt.graphics.Color green = new org.eclipse.swt.graphics.Color(d, 34, 197, 94);
			img = new Image(d, 16, 16);
			org.eclipse.swt.graphics.GC gc = new org.eclipse.swt.graphics.GC(img);
			gc.setAdvanced(true);
			gc.setAntialias(org.eclipse.swt.SWT.ON);
			gc.setTextAntialias(org.eclipse.swt.SWT.ON);
			gc.setBackground(c);
			gc.fillRoundRectangle(0, 0, 16, 16, 5, 5);
			gc.setForeground(white);
			org.eclipse.swt.graphics.Font f = new org.eclipse.swt.graphics.Font(d, "Sans", 8, org.eclipse.swt.SWT.BOLD);
			gc.setFont(f);
			org.eclipse.swt.graphics.Point e = gc.textExtent(letter);
			gc.drawText(letter, (16 - e.x) / 2, (16 - e.y) / 2, true);
			f.dispose();
			if (active) {
				gc.setBackground(white);
				gc.fillOval(9, 9, 7, 7);
				gc.setBackground(green);
				gc.fillOval(10, 10, 5, 5);
			}
			gc.dispose();
			c.dispose();
			white.dispose();
			green.dispose();
			registry.put(key, img);
		}
		return img;
	}

	private static final java.util.Map<Image, Image> STABLE = java.util.Collections
			.synchronizedMap(new java.util.WeakHashMap<>());

	/**
	 * A copy of an editor's title image that this plug-in owns. Editors dispose and replace their own images
	 * (on rename, connection change, close) while a tree row may still be painting the old one; a copy held by the
	 * registry (equal pixels share one copy) can never be disposed under the tree.
	 */
	public static Image stable(Image source) {
		if (source == null || source.isDisposed()) {
			return null;
		}
		Image cached = STABLE.get(source);
		if (cached != null && !cached.isDisposed()) {
			return cached;
		}
		org.eclipse.swt.graphics.ImageData data = source.getImageData();
		String key = "title:" + data.width + "x" + data.height + ":" + java.util.Arrays.hashCode(data.data) + ":"
				+ (data.alphaData == null ? 0 : java.util.Arrays.hashCode(data.alphaData)) + ":" + data.transparentPixel;
		Image copy = registry.get(key);
		if (copy == null) {
			registry.put(key, new Image(source.getDevice(), data));
			copy = registry.get(key);
		}
		STABLE.put(source, copy);
		return copy;
	}

	private boolean isRegistryEmpty() {
		return registry.get(ICON_PROJECT) == null;
	}

	private void registerIcons() {
		registry.put(ICON_PROJECT, getImageDescriptor(ICON_PROJECT));
		registry.put(ICON_FOLDER_OPEN, getImageDescriptor(ICON_FOLDER_OPEN));
		registry.put(ICON_FOLDER_CLOSED, getImageDescriptor(ICON_FOLDER_CLOSED));
		registry.put(ICON_CLOSE_TAB, getImageDescriptor(ICON_CLOSE_TAB));
		registry.put(ICON_PIN_TAB, getImageDescriptor(ICON_PIN_TAB));
	}

	private ImageDescriptor getImageDescriptor(String iconName) {
		Bundle bundle = FrameworkUtil.getBundle(getClass());
		URL url = FileLocator.find(bundle, new Path("icons/" + iconName), null);
		return ImageDescriptor.createFromURL(url);
	}

}
