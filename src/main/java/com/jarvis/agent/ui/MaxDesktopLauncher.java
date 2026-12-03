package com.jarvis.agent.ui;

import javafx.application.Application;

public final class MaxDesktopLauncher {

    private MaxDesktopLauncher() {
    }

    public static void main(String[] args) {

        System.setProperty(
                "max.forceEdgeTts",
                "true"
        );

        System.setProperty(
                "max.allowSarvamFallback",
                System.getProperty(
                        "max.allowSarvamFallback",
                        "true"
                )
        );

        Application.launch(
                MaxDesktopApp.class,
                args
        );
    }
}