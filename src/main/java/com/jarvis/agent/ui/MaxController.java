
package com.jarvis.agent.ui;

import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import com.jarvis.agent.core.AgentLoop;

import javafx.application.Platform;

public class MaxController {

    // ==========================================
    // ASSISTANT STATES
    // ==========================================

    public enum State {

        SLEEPING,
        LISTENING,
        THINKING,
        SPEAKING,
        KEYBOARD,
        ERROR,
        STOPPED
    }

    // ==========================================
    // FRONTEND CALLBACKS
    // ==========================================

    private final Consumer<State> stateListener;

    private final Consumer<String> conversationListener;

    // ==========================================
    // KEYBOARD MESSAGE QUEUE
    // ==========================================

    private final BlockingQueue<String> keyboardQueue =
            new LinkedBlockingQueue<>(20);

    // ==========================================
    // BACKEND LIFECYCLE
    // ==========================================

    private final AtomicBoolean running =
            new AtomicBoolean(false);

    private final AtomicBoolean shutdownRequested =
            new AtomicBoolean(false);

    private final Object lifecycleLock =
            new Object();

    private volatile Thread backendThread;

    private volatile Thread shutdownThread;

    private volatile AgentLoop activeAgentLoop;

    private volatile State currentState =
            State.STOPPED;

    // ==========================================
    // CONSTRUCTOR
    // ==========================================

    public MaxController(
            Consumer<State> stateListener,
            Consumer<String> conversationListener
    ) {

        this.stateListener =
                Objects.requireNonNull(stateListener);

        this.conversationListener =
                Objects.requireNonNull(conversationListener);
    }

    // ==========================================
    // START BACKEND
    // ==========================================

    public void startBackend(
            Runnable backendTask
    ) {

        Objects.requireNonNull(backendTask);

        synchronized (lifecycleLock) {

            if (shutdownRequested.get()) {

                return;
            }

            if (backendThread != null
                    && backendThread.isAlive()) {

                return;
            }

            keyboardQueue.clear();

            running.set(true);

            backendThread = new Thread(() -> {

                try {

                    if (!isRunning()) {

                        return;
                    }

                    publishMessage(
                            "SYSTEM: Max AI engine started."
                    );

                    backendTask.run();

                } catch (Exception e) {

                    if (isRunning()) {

                        publishState(State.ERROR);

                        publishMessage(
                                "SYSTEM: Backend error: "
                                        + e.getMessage()
                        );
                    }

                } finally {

                    running.set(false);

                    keyboardQueue.clear();

                    synchronized (lifecycleLock) {

                        activeAgentLoop = null;
                    }

                    publishState(State.STOPPED);

                    publishMessage(
                            "SYSTEM: Max AI engine stopped."
                    );
                }

            }, "Max-Backend-Thread");

            // Keep the JVM alive until backend
            // cleanup has completed.

            backendThread.setDaemon(false);

            backendThread.start();
        }
    }

    // ==========================================
    // REGISTER ACTIVE AGENT LOOP
    // ==========================================

    public boolean registerAgentLoop(
            AgentLoop agentLoop
    ) {

        Objects.requireNonNull(agentLoop);

        synchronized (lifecycleLock) {

            if (shutdownRequested.get()
                    || !running.get()) {

                return false;
            }

            if (activeAgentLoop != null
                    && activeAgentLoop != agentLoop) {

                return false;
            }

            activeAgentLoop = agentLoop;

            return true;
        }
    }

    // ==========================================
    // UNREGISTER AGENT LOOP
    // ==========================================

    public void unregisterAgentLoop(
            AgentLoop agentLoop
    ) {

        synchronized (lifecycleLock) {

            if (activeAgentLoop == agentLoop) {

                activeAgentLoop = null;
            }
        }
    }

    // ==========================================
    // UPDATE ASSISTANT STATE
    // ==========================================

    public void publishState(State state) {

        Objects.requireNonNull(state);

        if (shutdownRequested.get()
                && state != State.STOPPED) {

            return;
        }

        currentState = state;

        runOnJavaFXThread(() -> {

            if (!shutdownRequested.get()
                    || state == State.STOPPED) {

                stateListener.accept(state);
            }
        });
    }

    // ==========================================
    // UPDATE CONVERSATION PANEL
    // ==========================================

    public void publishMessage(String message) {

        if (message == null || message.isBlank()) {

            return;
        }

        runOnJavaFXThread(() ->

                conversationListener.accept(message)
        );
    }

    // ==========================================
    // RECEIVE FRONTEND KEYBOARD INPUT
    // ==========================================

    public boolean submitKeyboardMessage(
            String message
    ) {

        if (!isRunning()) {

            return false;
        }

        if (message == null || message.isBlank()) {

            return false;
        }

        if (currentState != State.KEYBOARD) {

            return false;
        }

        return keyboardQueue.offer(
                message.trim()
        );
    }

    // ==========================================
    // WAIT FOR KEYBOARD INPUT
    // ==========================================

    public String waitForKeyboardMessage()
            throws InterruptedException {

        while (isRunning()
                && !Thread.currentThread().isInterrupted()) {

            String message = keyboardQueue.poll(
                    250,
                    TimeUnit.MILLISECONDS
            );

            if (!isRunning()) {

                break;
            }

            if (message != null) {

                return message;
            }
        }

        throw new InterruptedException(
                "Max backend is stopping."
        );
    }

    // ==========================================
    // CLEAR PENDING KEYBOARD INPUT
    // ==========================================

    public void clearKeyboardMessages() {

        keyboardQueue.clear();
    }

    // ==========================================
    // CHECK BACKEND STATUS
    // ==========================================

    public boolean isRunning() {

        return running.get()
                && !shutdownRequested.get();
    }

    public boolean isShutdownRequested() {

        return shutdownRequested.get();
    }

    public boolean isBackendAlive() {

        Thread thread = backendThread;

        return thread != null
                && thread.isAlive();
    }

    public State getCurrentState() {

        return currentState;
    }

    // ==========================================
    // REQUEST PERMANENT BACKEND SHUTDOWN
    // ==========================================

    public void stopBackend() {

        synchronized (lifecycleLock) {

            if (!shutdownRequested.compareAndSet(
                    false,
                    true
            )) {

                return;
            }

            running.set(false);

            keyboardQueue.clear();

            AgentLoop agentLoop = activeAgentLoop;

            Thread thread = backendThread;

            // Resource cancellation must not block
            // the JavaFX Application Thread.

            shutdownThread = new Thread(() -> {

                System.out.println(
                        "MAX: Backend shutdown started."
                );

                try {

                    if (thread != null
                            && thread.isAlive()) {

                        thread.interrupt();
                    }

                    if (agentLoop != null) {

                        agentLoop.requestShutdown();
                    }

                } catch (Exception e) {

                    System.err.println(
                            "MAX: Backend shutdown warning: "
                                    + e.getMessage()
                    );

                } finally {

                    if (thread != null
                            && thread.isAlive()) {

                        thread.interrupt();
                    }

                    System.out.println(
                            "MAX: Shutdown cancellation requested."
                    );
                }

            }, "Max-Shutdown-Thread");

            shutdownThread.setDaemon(false);

            shutdownThread.start();
        }
    }

    // ==========================================
    // WAIT FOR BACKEND TERMINATION
    // ==========================================

    public boolean awaitBackendTermination(
            long timeoutMillis
    ) throws InterruptedException {

        // Never block the JavaFX interface.

        if (Platform.isFxApplicationThread()) {

            throw new IllegalStateException(
                    "Backend termination must be awaited "
                            + "outside the JavaFX thread."
            );
        }

        if (timeoutMillis < 0) {

            throw new IllegalArgumentException(
                    "Timeout cannot be negative."
            );
        }

        Thread cancellationWorker;

        Thread worker;

        synchronized (lifecycleLock) {

            cancellationWorker = shutdownThread;

            worker = backendThread;
        }

        if (worker == Thread.currentThread()
                || cancellationWorker
                        == Thread.currentThread()) {

            throw new IllegalStateException(
                    "A worker cannot wait for itself."
            );
        }

        long timeoutNanos =
                TimeUnit.MILLISECONDS.toNanos(
                        timeoutMillis
                );

        long startedAt = System.nanoTime();

        // Wait for the resource cancellation worker.

        if (!waitForThread(
                cancellationWorker,
                startedAt,
                timeoutNanos
        )) {

            return false;
        }

        // Wait for AgentLoop cleanup and release
        // of the single-instance file lock.

        return waitForThread(
                worker,
                startedAt,
                timeoutNanos
        );
    }

    // ==========================================
    // BOUNDED THREAD WAIT
    // ==========================================

    private boolean waitForThread(
            Thread thread,
            long startedAt,
            long timeoutNanos
    ) throws InterruptedException {

        if (thread == null || !thread.isAlive()) {

            return true;
        }

        long elapsed =
                System.nanoTime() - startedAt;

        long remaining =
                timeoutNanos - elapsed;

        if (remaining <= 0) {

            return !thread.isAlive();
        }

        long milliseconds =
                TimeUnit.NANOSECONDS.toMillis(
                        remaining
                );

        int nanoseconds = (int) (
                remaining
                        - TimeUnit.MILLISECONDS.toNanos(
                                milliseconds
                        )
        );

        thread.join(
                milliseconds,
                nanoseconds
        );

        return !thread.isAlive();
    }

    // ==========================================
    // THREAD-SAFE JAVAFX UPDATES
    // ==========================================

    private void runOnJavaFXThread(
            Runnable action
    ) {

        if (Platform.isFxApplicationThread()) {

            action.run();

        } else {

            Platform.runLater(action);
        }
    }
}
