
package com.jarvis.agent.core;

import java.util.Locale;
import java.util.Scanner;
import java.util.concurrent.atomic.AtomicBoolean;

import com.jarvis.agent.ui.MaxController;
import com.jarvis.agent.ui.MaxController.State;

import com.jarvis.agent.voice.SpeechToText;
import com.jarvis.agent.voice.TextToSpeech;
import com.jarvis.agent.voice.WakeWordDetector;

public class AgentLoop {

    private final JarvisAgent jarvisAgent;
    private final SpeechToText speechToText;
    private final TextToSpeech textToSpeech;
    private final WakeWordDetector wakeWordDetector;

    private final MaxController controller;
    private final Scanner scanner;

    // ==========================================
    // BACKEND SHUTDOWN MANAGEMENT
    // ==========================================

    private final AtomicBoolean shutdownRequested =
            new AtomicBoolean(false);

    private volatile Thread agentThread;

    // ==========================================
    // CONSOLE MODE CONSTRUCTOR
    // ==========================================

    public AgentLoop() {

        this(null);
    }

    // ==========================================
    // DESKTOP MODE CONSTRUCTOR
    // ==========================================

    public AgentLoop(MaxController controller) {

        this.controller = controller;

        this.jarvisAgent = new JarvisAgent();
        this.speechToText = new SpeechToText();
        this.textToSpeech = new TextToSpeech();
        this.wakeWordDetector = new WakeWordDetector();

        this.scanner = controller == null
                ? new Scanner(System.in)
                : null;
    }

    // ==========================================
    // PERMANENT BACKEND SHUTDOWN
    // ==========================================

    public void requestShutdown() {

        boolean firstRequest =
                shutdownRequested.compareAndSet(
                        false,
                        true
                );

        if (firstRequest) {

            System.out.println(
                    "MAX: Permanent shutdown requested."
            );
        }

        // Interrupt the backend thread to cancel
        // HTTP requests, keyboard waits and delays.

        Thread currentAgentThread = agentThread;

        if (currentAgentThread != null
                && currentAgentThread
                        != Thread.currentThread()) {

            currentAgentThread.interrupt();
        }

        // Cancel active audio generation and playback.

        try {

            textToSpeech.requestShutdown();

        } catch (Exception e) {

            System.err.println(
                    "MAX: TTS shutdown warning: "
                            + e.getMessage()
            );
        }

        // Terminate the Shruti speech bridge.

        try {

            speechToText.requestShutdown();

        } catch (Exception e) {

            System.err.println(
                    "MAX: Speech recognition shutdown warning: "
                            + e.getMessage()
            );
        }

        // Release the wake-word microphone.

        try {

            wakeWordDetector.requestShutdown();

        } catch (Exception e) {

            System.err.println(
                    "MAX: Wake-word shutdown warning: "
                            + e.getMessage()
            );
        }

        clearKeyboardMessages();
    }

    // ==========================================
    // MAIN ASSISTANT LIFECYCLE
    // ==========================================

    public void start() {

        agentThread = Thread.currentThread();

        try {

            if (!isRunning()) {

                return;
            }

            System.out.println("\n=================================");
            System.out.println("          MAX AI ASSISTANT");
            System.out.println("=================================");
            System.out.println("Hello! I am Max.");
            System.out.println("Waiting for wake word: Max");
            System.out.println("---------------------------------");

            publishMessage(
                    "SYSTEM: Max AI Assistant initialized."
            );

            while (isRunning()) {

                boolean voiceMode = true;

                clearKeyboardMessages();

                // Desktop frontend will remain hidden
                // while Max is sleeping.

                publishState(State.SLEEPING);

                try {

                    boolean detected =
                            wakeWordDetector.waitForWakeWord();

                    if (!isRunning()) {

                        break;
                    }

                    if (!detected) {

                        continue;
                    }

                    // Desktop frontend will appear
                    // when the wake word is detected.

                    publishState(State.LISTENING);

                    publishMessage(
                    		"MAX: Yes? Preparing voice recognition."
                    );

                } catch (Exception e) {

                    if (!isRunning()) {

                        break;
                    }

                    publishMessage(
                            "SYSTEM: Wake-word detection error: "
                                    + e.getMessage()
                    );

                    publishState(State.ERROR);

                    try {

                        Thread.sleep(2000);

                    } catch (InterruptedException interrupted) {

                        Thread.currentThread().interrupt();

                        return;
                    }

                    continue;
                }

                // Continue conversation until Exit.
                // No repeated wake word required.

                while (isRunning()) {

                    String userMessage;

                    try {

                        if (voiceMode) {

                            publishState(State.LISTENING);

                            userMessage =
                                    speechToText.listen().trim();

                        } else {

                            publishState(State.KEYBOARD);

                            userMessage =
                                    readKeyboardMessage();

                            if (userMessage == null) {

                                return;
                            }
                        }

                        if (!isRunning()) {

                            return;
                        }

                        if (!userMessage.isBlank()) {

                            publishMessage(
                                    (voiceMode
                                            ? "YOU (Voice): "
                                            : "YOU (Keyboard): ")
                                            + userMessage
                            );
                        }

                    } catch (InterruptedException e) {

                        Thread.currentThread().interrupt();

                        return;

                    } catch (Exception e) {

                        if (!isRunning()) {

                            return;
                        }

                        publishMessage(
                                "SYSTEM: Input error: "
                                        + e.getMessage()
                        );

                        // Preserve automatic keyboard fallback.

                        if (voiceMode) {

                            voiceMode = false;

                            speechToText.close();

                            if (!isRunning()) {

                                return;
                            }

                            String response =
                                    "Speech recognition is "
                                    + "currently unavailable. "
                                    + "Keyboard mode activated. "
                                    + "You can type your "
                                    + "message now.";

                            speakResponse(response, true);

                            continue;
                        }

                        return;
                    }

                    // Ignore empty messages.

                    if (userMessage.isBlank()) {

                        continue;
                    }

                    // ==================================
                    // EXIT COMMAND
                    // ==================================

                    if (isExitCommand(userMessage)) {

                        publishMessage(
                                "MAX: Ending this conversation."
                        );

                        // Close only the active speech bridge.
                        // Do not permanently shut down Max.

                        speechToText.close();

                        clearKeyboardMessages();

                        if (!isRunning()) {

                            return;
                        }

                        speakResponse(
                                "Goodbye! Say Max whenever "
                                + "you need me again.",
                                true
                        );

                        if (!isRunning()) {

                            return;
                        }

                        // Frontend will hide automatically.
                        // Wake-word detection remains available.

                        publishState(State.SLEEPING);

                        publishMessage(
                                "MAX: Now sleeping. "
                                + "Say 'Max' to start again."
                        );

                        break;
                    }

                    // ==================================
                    // SWITCH TO KEYBOARD MODE
                    // ==================================

                    if (isKeyboardCommand(userMessage)) {

                        if (!voiceMode) {

                            publishMessage(
                                    "MAX: Keyboard mode is already active."
                            );

                            continue;
                        }

                        voiceMode = false;

                        // Keep Shruti initialized during keyboard mode.
                        // The microphone is released after each recording.
                        // No LISTEN commands are sent in keyboard mode.

                        System.out.println(
                                "MAX: Shruti paused for keyboard mode."
                        );

                        clearKeyboardMessages();

                        if (!isRunning()) {

                            return;
                        }

                        speakResponse(
                                "Keyboard mode activated. "
                                + "You can type your message now.",
                                true
                        );

                        if (!isRunning()) {

                            return;
                        }

                        publishState(State.KEYBOARD);

                        continue;
                    }

                    // ==================================
                    // SWITCH TO VOICE MODE
                    // ==================================

                    if (isVoiceCommand(userMessage)) {

                        if (voiceMode) {

                            publishMessage(
                                    "MAX: Voice mode is already active."
                            );

                            continue;
                        }

                        clearKeyboardMessages();

                        if (!isRunning()) {

                            return;
                        }

                        publishMessage(
                                "MAX: Resuming Shruti voice recognition..."
                        );

                        voiceMode = true;

                        publishState(State.LISTENING);

                        continue;
                    }

                    // ==================================
                    // GENERATE REAL AI RESPONSE
                    // ==================================

                    try {

                        publishState(State.THINKING);

                        String response =
                                jarvisAgent.processMessage(
                                        userMessage
                                );

                        if (!isRunning()) {

                            return;
                        }

                        if (response != null
                                && !response.isBlank()) {

                            speakResponse(response, false);
                        }

                    } catch (Exception e) {

                        if (!isRunning()) {

                            return;
                        }

                        publishMessage(
                                "SYSTEM: AI response error: "
                                        + e.getMessage()
                        );
                    }

                    if (isRunning() && voiceMode) {

                        publishMessage(
                                "MAX: I'm listening. Go ahead."
                        );
                    }
                }
            }

        } finally {

            // Permanent cleanup is performed only
            // when the complete agent loop terminates.

            try {

                requestShutdown();

            } finally {

                try {

                    speechToText.close();

                } finally {

                    try {

                        wakeWordDetector.close();

                    } finally {

                        clearKeyboardMessages();

                        agentThread = null;

                        publishState(State.STOPPED);

                        publishMessage(
                                "SYSTEM: Max assistant closed."
                        );
                    }
                }
            }
        }
    }

    // ==========================================
    // SPEECH RESPONSE
    // ==========================================

    private void speakResponse(
            String response,
            boolean freeAnnouncement
    ) {

        if (!isRunning()
                || response == null
                || response.isBlank()) {

            return;
        }

        publishMessage("MAX: " + response);

        publishState(State.SPEAKING);

        if (freeAnnouncement) {

            // System announcements use Edge TTS.
            // No Sarvam credits consumed.

            textToSpeech.speakFree(response);

        } else {

            // Existing language detection,
            // Sarvam usage limits and Edge fallback.

            textToSpeech.speak(response);
        }
    }

    // ==========================================
    // KEYBOARD INPUT
    // ==========================================

    private String readKeyboardMessage()
            throws InterruptedException {

        if (controller != null) {

            return controller
                    .waitForKeyboardMessage()
                    .trim();
        }

        System.out.print("YOU (Keyboard): ");

        if (!scanner.hasNextLine()) {

            return null;
        }

        return scanner.nextLine().trim();
    }

    private void clearKeyboardMessages() {

        if (controller != null) {

            controller.clearKeyboardMessages();
        }
    }

    // ==========================================
    // FRONTEND STATE COMMUNICATION
    // ==========================================

    private void publishState(State state) {

        if (controller != null) {

            controller.publishState(state);
        }
    }

    private void publishMessage(String message) {

        System.out.println(message);

        if (controller != null) {

            controller.publishMessage(message);
        }
    }

    // ==========================================
    // BACKEND LIFECYCLE CHECK
    // ==========================================

    private boolean isRunning() {

        if (shutdownRequested.get()) {

            return false;
        }

        if (Thread.currentThread().isInterrupted()) {

            return false;
        }

        return controller == null
                || controller.isRunning();
    }

    // ==========================================
    // COMMAND NORMALIZATION
    // ==========================================

    private String normalizeCommand(String message) {

        if (message == null) {
            return "";
        }

        String normalized = message
                .toLowerCase(Locale.ROOT)
                .replaceAll("[,.!?]+", " ")
                .replaceAll("\\s+", " ")
                .trim();

        String previous;

        do {
            previous = normalized;

            normalized = normalized.replaceFirst(
                    "^(?:hey max|okay max|ok max|max|buddy|please|i said|i told you to|can you|could you|would you|will you|i want you to)\\s+",
                    ""
            ).trim();

            normalized = normalized.replaceFirst(
                    "\\s+(?:please|buddy|max)$",
                    ""
            ).trim();

        } while (!normalized.equals(previous));

        return normalized;
    }

    // ==========================================
    // EXIT COMMANDS
    // ==========================================

    private boolean isExitCommand(String message) {

        String normalized =
                normalizeCommand(message);

        return normalized.equals("exit")
                || normalized.equals("max exit")
                || normalized.equals("i said exit")
                || normalized.equals("please exit")
                || normalized.equals("exit max")
                || normalized.equals("max please exit");
    }

    // ==========================================
    // KEYBOARD MODE COMMANDS
    // ==========================================

    private boolean isKeyboardCommand(String message) {

        String normalized =
                normalizeCommand(message);

        return normalized.equals("keyboard")
                || normalized.equals("keyboard mode")
                || normalized.equals("keyboard mode on")
                || normalized.equals("switch to keyboard")
                || normalized.equals("switch to keyboard mode")
                || normalized.equals("max keyboard mode")
                || normalized.equals("activate keyboard mode")
                || normalized.equals("situ to keyboard")
                || normalized.equals("keyboard mode activate");
    }

    // ==========================================
    // VOICE AND NORMAL MODE COMMANDS
    // ==========================================

    private boolean isVoiceCommand(String message) {

        String normalized =
                normalizeCommand(message);

        return normalized.equals("voice")
                || normalized.equals("voice mode")
                || normalized.equals("voice mode on")
                || normalized.equals("switch to voice")
                || normalized.equals("switch to voice mode")
                || normalized.equals("max voice mode")
                || normalized.equals("activate voice mode")
                || normalized.equals("keyboard mode off")
                || normalized.equals("microphone mode")
                || normalized.equals("normal mode")
                || normalized.equals("back to normal mode")
                || normalized.equals("back to voice mode")
                || normalized.equals("switch to normal mode")
                || normalized.equals("return to normal mode")
                || normalized.equals("return to voice mode")
                || normalized.equals("resume voice mode")
                || normalized.equals("activate normal mode")
                || normalized.equals("max normal mode")
                || normalized.equals("max back to normal mode");
    }
}
