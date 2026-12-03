package com.jarvis.agent.voice;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public class SpeechToText {

    private static final String PYTHON_PATH =
            System.getProperty(
                    "max.shruti.python",
                    Path.of(
                            System.getProperty("user.home"),
                            "ShrutiTest",
                            ".venv",
                            "Scripts",
                            "python.exe"
                    ).toString()
            );

    private static final String SCRIPT_PATH =
            "max_shruti_bridge.py";

    private static final String PROJECT_DIRECTORY =
            System.getProperty(
                    "max.shruti.directory",
                    Path.of(
                            System.getProperty("user.home"),
                            "ShrutiTest"
                    ).toString()
            );

    private static final long RESPONSE_TIMEOUT_SECONDS = 120;

    private final ObjectMapper objectMapper =
            new ObjectMapper();

    private final AtomicBoolean shutdownRequested =
            new AtomicBoolean(false);

    private final Object processLock =
            new Object();

    private volatile Process process;

    private volatile FutureTask<String> pendingResponse;

    private BufferedWriter writer;

    private BufferedReader reader;

    // ==========================================
    // SHUTDOWN STATUS
    // ==========================================

    private boolean isShutdownRequested() {

        return shutdownRequested.get()
                || Thread.currentThread().isInterrupted();
    }

    private void checkShutdown() throws InterruptedException {

        if (isShutdownRequested()) {

            throw new InterruptedException(
                    "Shruti operation cancelled."
            );
        }
    }

    // ==========================================
    // START SHRUTI PYTHON BRIDGE
    // ==========================================

    private void startBridge() throws Exception {

        checkShutdown();

        if (process != null
                && process.isAlive()
                && writer != null
                && reader != null) {

            return;
        }

        close();

        synchronized (processLock) {

            checkShutdown();

            ProcessBuilder builder =
                    new ProcessBuilder(
                            PYTHON_PATH,
                            "-u",
                            SCRIPT_PATH
                    );

            builder.directory(
                    Path.of(PROJECT_DIRECTORY).toFile()
            );

            builder.redirectError(
                    ProcessBuilder.Redirect.INHERIT
            );

            builder.environment().put(
                    "CACTUS_TELEMETRY",
                    "0"
            );

            builder.environment().put(
                    "PYTHONIOENCODING",
                    "utf-8"
            );

            builder.environment().put(
                    "PYTHONUTF8",
                    "1"
            );

            System.out.println(
                    "MAX: Starting Shruti speech bridge..."
            );

            process = builder.start();

            writer = new BufferedWriter(
                    new OutputStreamWriter(
                            process.getOutputStream(),
                            StandardCharsets.UTF_8
                    )
            );

            reader = new BufferedReader(
                    new InputStreamReader(
                            process.getInputStream(),
                            StandardCharsets.UTF_8
                    )
            );

            checkShutdown();
        }
    }

    // ==========================================
    // READ RESPONSE WITH TIMEOUT
    // ==========================================

    private String readResponse() throws Exception {

        checkShutdown();

        BufferedReader currentReader = reader;

        if (currentReader == null) {

            throw new IOException(
                    "Shruti response stream is unavailable."
            );
        }

        FutureTask<String> responseTask =
                new FutureTask<>(currentReader::readLine);

        Thread responseThread =
                new Thread(
                        responseTask,
                        "Max-Shruti-Response"
                );

        responseThread.setDaemon(true);

        synchronized (processLock) {

            checkShutdown();

            pendingResponse = responseTask;

            responseThread.start();
        }

        try {

            return responseTask.get(
                    RESPONSE_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
            );

        } catch (TimeoutException e) {

            terminateProcess(process);

            responseTask.cancel(true);

            throw new IOException(
                    "Shruti did not respond within "
                            + RESPONSE_TIMEOUT_SECONDS
                            + " seconds.",
                    e
            );

        } catch (ExecutionException e) {

            throw new IOException(
                    "Could not read Shruti response.",
                    e.getCause()
            );

        } finally {

            synchronized (processLock) {

                if (pendingResponse == responseTask) {

                    pendingResponse = null;
                }
            }
        }
    }

    // ==========================================
    // LISTEN USING SHRUTI
    // ==========================================

    public synchronized String listen()
            throws Exception {

        try {

            checkShutdown();

            startBridge();

            checkShutdown();

            System.out.println(
                    "MAX: Listening with Shruti..."
            );

            writer.write("LISTEN");

            writer.newLine();

            writer.flush();

            String jsonResponse = readResponse();

            checkShutdown();

            if (jsonResponse == null) {

                throw new IOException(
                        "Shruti bridge stopped unexpectedly."
                );
            }

            JsonNode response =
                    objectMapper.readTree(jsonResponse);

            if (response == null
                    || !response.isObject()) {

                throw new IOException(
                        "Invalid response from Shruti bridge."
                );
            }

            String status =
                    response.path("status").asText("");

            if (!"success".equals(status)) {

                String error =
                        response.path("error").asText(
                                "Unknown recognition error."
                        );

                throw new IOException(
                        "Shruti recognition failed: " + error
                );
            }

            return response.path("text")
                    .asText("")
                    .trim();

        } catch (Exception e) {

            boolean cancelled =
                    isShutdownRequested()
                    || e instanceof InterruptedException;

            if (!cancelled) {

                System.out.println(
                        "MAX: Shruti bridge error: "
                                + e.getMessage()
                );
            }

            // Terminate a failed bridge before
            // closing its communication streams.

            terminateProcess(process);

            close();

            if (cancelled) {

                Thread.currentThread().interrupt();

                throw new InterruptedException(
                        "Shruti listening cancelled."
                );
            }

            throw e;
        }
    }

    // ==========================================
    // TERMINATE PYTHON AND CHILD PROCESSES
    // ==========================================

    private void terminateProcess(
            Process currentProcess) {

        if (currentProcess == null) {

            return;
        }

        try {

            List<ProcessHandle> children =
                    currentProcess.descendants().toList();

            for (ProcessHandle child : children.reversed()) {

                try {

                    if (child.isAlive()) {

                        child.destroyForcibly();
                    }

                } catch (Exception e) {

                    System.err.println(
                            "MAX: Shruti child cleanup warning: "
                                    + e.getMessage()
                    );
                }
            }

        } catch (Exception e) {

            System.err.println(
                    "MAX: Shruti process tree warning: "
                            + e.getMessage()
            );
        }

        try {

            if (currentProcess.isAlive()) {

                currentProcess.destroyForcibly();
            }

        } catch (Exception e) {

            System.err.println(
                    "MAX: Shruti process cleanup warning: "
                            + e.getMessage()
            );
        }
    }

    // ==========================================
    // PERMANENT SHUTDOWN
    // ==========================================

    public void requestShutdown() {

        shutdownRequested.set(true);

        synchronized (processLock) {

            terminateProcess(process);

            FutureTask<String> task = pendingResponse;

            if (task != null) {

                task.cancel(true);
            }
        }
    }

    // ==========================================
    // TEMPORARY OR PERMANENT BRIDGE CLEANUP
    // ==========================================

    public synchronized void close() {

        Process currentProcess = process;

        try {

            if (isShutdownRequested()) {

                terminateProcess(currentProcess);

            } else if (currentProcess != null
                    && currentProcess.isAlive()
                    && writer != null) {

                try {

                    writer.write("EXIT");

                    writer.newLine();

                    writer.flush();

                } catch (IOException e) {

                    terminateProcess(currentProcess);
                }
            }

            if (currentProcess != null
                    && currentProcess.isAlive()) {

                boolean completed =
                        currentProcess.waitFor(
                                5,
                                TimeUnit.SECONDS
                        );

                if (!completed) {

                    terminateProcess(currentProcess);

                    currentProcess.waitFor(
                            2,
                            TimeUnit.SECONDS
                    );
                }
            }

        } catch (InterruptedException e) {

            terminateProcess(currentProcess);

            Thread.currentThread().interrupt();

        } finally {

            terminateProcess(currentProcess);

            FutureTask<String> task = pendingResponse;

            if (task != null) {

                task.cancel(true);
            }

            if (writer != null) {

                try {

                    writer.close();

                } catch (IOException e) {

                    // Process stream may already be closed.
                }
            }

            if (reader != null) {

                try {

                    reader.close();

                } catch (IOException e) {

                    // Process stream may already be closed.
                }
            }

            synchronized (processLock) {

                if (currentProcess != null
                        && currentProcess.isAlive()) {

                    System.err.println(
                            "MAX: Shruti process termination "
                                    + "could not be confirmed."
                    );

                } else {

                    process = null;
                }

                writer = null;

                reader = null;

                pendingResponse = null;
            }
        }
    }
}