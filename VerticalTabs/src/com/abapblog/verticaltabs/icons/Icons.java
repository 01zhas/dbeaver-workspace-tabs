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
