
package com.jarvis.agent.voice;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.TargetDataLine;

import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public class WakeWordDetector implements AutoCloseable {

    private static final String MODEL_PATH =
            "vosk-model-small-en-us-0.15";

    private static final float SAMPLE_RATE = 16000.0f;

    private final ObjectMapper mapper =
            new ObjectMapper();

    private final AtomicBoolean shutdownRequested =
            new AtomicBoolean(false);

    private final Object microphoneLock =
            new Object();

    private volatile TargetDataLine activeMicrophone;

    private Model model;

    // ==========================================
    // LOAD VOSK WAKE-WORD MODEL
    // ==========================================

    private void loadModel() throws IOException {

        if (model == null) {

            LibVosk.setLogLevel(LogLevel.WARNINGS);

            System.out.println(
                    "Loading Max wake-word detector..."
            );

            model = new Model(MODEL_PATH);
        }
    }

    // ==========================================
    // MICROPHONE AUDIO CONFIGURATION
    // ==========================================

    private AudioFormat getAudioFormat() {

        return new AudioFormat(
                SAMPLE_RATE,
                16,
                1,
                true,
                false
        );
    }

    // ==========================================
    // CHECK SHUTDOWN STATUS
    // ==========================================

    private boolean isShutdownRequested() {

        return shutdownRequested.get()
                || Thread.currentThread().isInterrupted();
    }

    // ==========================================
    // OPEN AND REGISTER MICROPHONE
    // ==========================================

    private TargetDataLine openMicrophone()
            throws Exception {

        synchronized (microphoneLock) {

            if (isShutdownRequested()) {

                return null;
            }

            AudioFormat format = getAudioFormat();

            DataLine.Info info =
                    new DataLine.Info(
                            TargetDataLine.class,
                            format
                    );

            TargetDataLine microphone =
                    (TargetDataLine) AudioSystem.getLine(info);

            try {

                microphone.open(format);

                activeMicrophone = microphone;

                if (isShutdownRequested()) {

                    releaseMicrophone(microphone);

                    return null;
                }

                microphone.start();

                return microphone;

            } catch (Exception e) {

                releaseMicrophone(microphone);

                throw e;
            }
        }
    }

    // ==========================================
    // WAIT FOR MAX WAKE WORD
    // ==========================================

    public synchronized boolean waitForWakeWord()
            throws Exception {

        if (isShutdownRequested()) {

            return false;
        }

        TargetDataLine microphone = null;

        try {

            loadModel();

            if (isShutdownRequested()) {

                return false;
            }

            microphone = openMicrophone();

            if (microphone == null
                    || isShutdownRequested()) {

                return false;
            }

            try (Recognizer recognizer =
                         new Recognizer(model, SAMPLE_RATE)) {

                System.out.println(
                        "MAX is sleeping. Say 'Max' to wake up."
                );

                byte[] buffer = new byte[4096];

                while (!isShutdownRequested()) {

                    int bytesRead = microphone.read(
                            buffer,
                            0,
                            buffer.length
                    );

                    if (isShutdownRequested()) {

                        return false;
                    }

                    if (!microphone.isOpen()) {

                        throw new IOException(
                                "Wake-word microphone closed unexpectedly."
                        );
                    }

                    if (bytesRead <= 0) {

                        continue;
                    }

                    if (recognizer.acceptWaveForm(
                            buffer,
                            bytesRead)) {

                        String resultJson =
                                recognizer.getResult();

                        JsonNode result =
                                mapper.readTree(resultJson);

                        String recognizedText =
                                result.path("text").asText();

                        if (recognizedText.matches(
                                ".*\\bmax\\b.*")) {

                            if (isShutdownRequested()) {

                                return false;
                            }

                            System.out.println(
                                    "MAX: Wake word detected!"
                            );

                            return true;
                        }
                    }
                }
            }

            return false;

        } catch (Exception e) {

            if (isShutdownRequested()) {

                return false;
            }

            throw e;

        } finally {

            releaseMicrophone(microphone);
        }
    }

    // ==========================================
    // RELEASE MICROPHONE SAFELY
    // ==========================================

    private void releaseMicrophone(
            TargetDataLine microphone) {

        if (microphone == null) {

            return;
        }

        synchronized (microphoneLock) {

            try {

                if (microphone.isOpen()) {

                    microphone.close();
                }

            } catch (Exception e) {

                System.err.println(
                        "MAX: Microphone cleanup warning: "
                        + e.getMessage()
                );

            } finally {

                if (activeMicrophone == microphone) {

                    activeMicrophone = null;
                }
            }
        }
    }

    // ==========================================
    // REQUEST PERMANENT SHUTDOWN
    // ==========================================

    public void requestShutdown() {

        shutdownRequested.set(true);

        TargetDataLine microphone =
                activeMicrophone;

        if (microphone != null) {

            releaseMicrophone(microphone);
        }
    }

    // ==========================================
    // LEGACY METHOD COMPATIBILITY
    // ==========================================

    public void startStopListening(
            TextToSpeech textToSpeech) {

        // Spoken Stop functionality is disabled.
        // Retained only for source compatibility.
    }

    public void stopStopListening() {

        // No legacy Stop listener is running.
    }

    // ==========================================
    // RELEASE VOSK RESOURCES
    // ==========================================

    @Override
    public void close() {

        requestShutdown();

        synchronized (this) {

            if (model != null) {

                try {

                    model.close();

                } finally {

                    model = null;
                }
            }
        }
    }
}
