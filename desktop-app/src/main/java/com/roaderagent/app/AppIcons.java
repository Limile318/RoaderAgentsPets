package com.roaderagent.app;

import javafx.scene.image.Image;
import javafx.stage.Stage;

import java.io.InputStream;

/**
 * Loads the fixed product icon shipped inside the desktop jar. The icon is independent of the
 * animated avatar model; changing the avatar never changes the application icon.
 */
public final class AppIcons
{
    /** Classpath location of the 256 x 256 transparent PNG. */
    public static final String RESOURCE = "/icons/amiya-app.png";

    private static Image image;
    private static boolean attempted;

    private AppIcons()
    {
    }

    /**
     * Returns the decoded JavaFX icon, or null when the resource is missing or invalid.
     *
     * @return icon image or null
     */
    public static synchronized Image image()
    {
        if (!attempted)
        {
            attempted = true;
            try (InputStream input = AppIcons.class.getResourceAsStream(RESOURCE))
            {
                if (input != null)
                {
                    Image loaded = new Image(input);
                    if (!loaded.isError() && loaded.getWidth() > 0)
                    {
                        image = loaded;
                    }
                }
            }
            catch (Exception ignored)
            {
                image = null;
            }
        }
        return image;
    }

    /**
     * Applies the product icon to every visible system-window surface. A missing resource
     * leaves the platform default; the tray keeps its own fallback.
     *
     * @param stage target stage, may be null
     */
    public static void apply(Stage stage)
    {
        if (stage == null)
        {
            return;
        }
        Image icon = image();
        if (icon != null && (stage.getIcons().isEmpty() || !stage.getIcons().contains(icon)))
        {
            stage.getIcons().setAll(icon);
        }
    }
}
