package com.roaderagent.renderer;

import javafx.application.Application;

/**
 * Plain launcher so the fat jar can start JavaFX from the classpath. A main class that
 * extends Application triggers the "JavaFX runtime components are missing" launcher check
 * when module-path is not used.
 */
public final class PetRendererMain
{
    private PetRendererMain()
    {
    }

    /**
     * Starts the renderer.
     *
     * @param args renderer arguments
     */
    public static void main(String[] args)
    {
        Application.launch(PetRendererApp.class, args);
    }
}
