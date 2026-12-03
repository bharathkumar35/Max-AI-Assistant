package com.jarvis.agent.core;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public class Main {

    private static final Path LOCK_FILE = Path.of(
            System.getProperty("user.home"),
            ".max",
            "max_instance.lock"
    );

    public static void main(String[] args) {

        try {
            Files.createDirectories(LOCK_FILE.getParent());

            try (FileChannel channel = FileChannel.open(
                    LOCK_FILE,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE)) {

                FileLock lock;

                try {
                    lock = channel.tryLock();

                } catch (OverlappingFileLockException e) {
                    lock = null;
                }

                if (lock == null) {
                    System.out.println(
                            "MAX: Another instance is already running."
                    );
                    return;
                }

                try (FileLock instanceLock = lock) {

                    System.out.println(
                            "Initializing Max AI Assistant..."
                    );

                    JarvisAgent agent = new JarvisAgent();

                    System.out.println(
                            "Agent Name: " + agent.getAgentName()
                    );

                    System.out.println(
                            "AI Provider: Google Gemini"
                    );

                    System.out.println(
                            "Java Version: "
                            + System.getProperty("java.version")
                    );

                    AgentLoop agentLoop = new AgentLoop();

                    agentLoop.start();
                }
            }

        } catch (IOException e) {

            System.err.println(
                    "MAX: Unable to acquire or manage the instance lock."
            );

            System.err.println(
                    "MAX: " + e.getMessage()
            );

            System.exit(1);
        }
    }
}