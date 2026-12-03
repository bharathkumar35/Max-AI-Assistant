
package com.jarvis.agent.voice;

import com.jarvis.agent.config.PersonalConfig;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import java.time.Duration;

import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

public class TextToSpeech {

    // ==========================================
    // SARVAM AI CONFIGURATION
    // ==========================================

    private static final String API_URL =
            "https://api.sarvam.ai/text-to-speech";

    private static final String MODEL =
            "bulbul:v4-flash";

    private static final String TELUGU_VOICE =
            "tarun_te_narration";

    // ==========================================
    // MICROSOFT EDGE TTS CONFIGURATION
    // ==========================================

    private static final String EDGE_TELUGU_VOICE =
            "te-IN-MohanNeural";

    private static final String EDGE_ENGLISH_VOICE =
            "en-IN-PrabhatNeural";

    private static final String EDGE_PYTHON =
            System.getProperty(
                    "max.edge.python",
                    Path.of(
                            System.getProperty("user.home"),
                            "EdgeTTSTest",
                            ".venv",
                            "Scripts",
                            "python.exe"
                    ).toString()
            );

    private static final String VLC_PATH =
            System.getProperty(
                    "max.vlc.path",
                    Path.of(
                            System.getenv().getOrDefault(
                                    "ProgramFiles",
                                    "C:\\Program Files"
                            ),
                            "VideoLAN",
                            "VLC",
                            "vlc.exe"
                    ).toString()
            );

    // ==========================================
    // AUDIO STORAGE
    // ==========================================

    private static final Path AUDIO_FOLDER =
            Path.of("MaxAudio")
                    .toAbsolutePath()
                    .normalize();

    // ==========================================
    // SARVAM CREDIT PROTECTION
    // ==========================================

    private static final long DEFAULT_CHARACTER_LIMIT =
            10000L;

    private static final Path USAGE_FILE =
            Path.of(
                    System.getProperty("user.home"),
                    ".max",
                    "sarvam_usage.txt"
            );

    private final long sarvamCharacterLimit =
            loadCharacterLimit();

    private boolean sarvamDisabledForSession =
            false;

    // ==========================================
    // PRONUNCIATION CONFIGURATION
    // ==========================================

    private static final String WRITTEN_NAME = PersonalConfig.englishName();

    private static final String TELUGU_NAME_PRONUNCIATION = PersonalConfig.teluguPronunciation();

    private static final String ENGLISH_NAME_PRONUNCIATION = PersonalConfig.englishPronunciation();

    // ==========================================
    // HTTP AND JSON
    // ==========================================

    private final HttpClient httpClient =
            HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(30))
                    .build();

    private final ObjectMapper mapper =
            new ObjectMapper();

    // ==========================================
    // SHUTDOWN AND PROCESS MANAGEMENT
    // ==========================================

    private final AtomicBoolean shutdownRequested =
            new AtomicBoolean(false);

    private final Object processLock =
            new Object();

    private volatile Process activeEdgeProcess;

    private volatile Process activeVlcProcess;

    private boolean isShutdownRequested() {

        return shutdownRequested.get()
                || Thread.currentThread().isInterrupted();
    }

    private void checkShutdown()
            throws InterruptedException {

        if (isShutdownRequested()) {

            throw new InterruptedException(
                    "Max TTS shutdown requested."
            );
        }
    }

    // ==========================================
    // SAFE PROCESS STARTUP
    // ==========================================

    private Process startTrackedProcess(
            ProcessBuilder builder,
            boolean edgeProcess)
            throws IOException, InterruptedException {

        synchronized (processLock) {

            checkShutdown();

            Process process = builder.start();

            if (edgeProcess) {

                activeEdgeProcess = process;

            } else {

                activeVlcProcess = process;
            }

            if (isShutdownRequested()) {

                terminateProcess(process);

                throw new InterruptedException(
                        "TTS process startup cancelled."
                );
            }

            return process;
        }
    }

    // ==========================================
    // SAFE PROCESS TERMINATION
    // ==========================================

    private void terminateProcess(
            Process process) {

        if (process == null) {

            return;
        }

        try {

            // Stop child processes owned by
            // this particular TTS process.

            process.descendants().forEach(child -> {

                try {

                    if (child.isAlive()) {

                        child.destroyForcibly();
                    }

                } catch (Exception e) {

                    System.err.println(
                            "MAX: TTS child cleanup warning: "
                            + describeException(e)
                    );
                }
            });

            if (process.isAlive()) {

                process.destroyForcibly();
            }

        } catch (Exception e) {

            System.err.println(
                    "MAX: TTS process cleanup warning: "
                    + describeException(e)
            );
        }
    }

    private void releaseTrackedProcess(
            Process process,
            boolean edgeProcess) {

        if (process == null) {

            return;
        }

        terminateProcess(process);

        boolean terminated = !process.isAlive();

        try {

            if (!terminated) {

                terminated = process.waitFor(
                        2,
                        TimeUnit.SECONDS
                );
            }

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();
        }

        synchronized (processLock) {

            // Retain the reference if termination
            // has not yet been confirmed.

            if (terminated || !process.isAlive()) {

                if (edgeProcess
                        && activeEdgeProcess == process) {

                    activeEdgeProcess = null;

                } else if (!edgeProcess
                        && activeVlcProcess == process) {

                    activeVlcProcess = null;
                }
            }
        }
    }

    // ==========================================
    // PERMANENT TTS SHUTDOWN
    // ==========================================

    public void requestShutdown() {

        shutdownRequested.set(true);

        synchronized (processLock) {

            terminateProcess(activeEdgeProcess);

            terminateProcess(activeVlcProcess);
        }
    }

    // ==========================================
    // SAFE EXCEPTION DIAGNOSTICS
    // ==========================================

    private String describeException(Throwable error) {

        if (error == null) {

            return "Unknown error";
        }

        StringBuilder description =
                new StringBuilder(
                        error.getClass().getName()
                );

        String message = error.getMessage();

        if (message != null && !message.isBlank()) {

            String apiKey =
                    System.getenv("SARVAM_API_KEY");

            if (apiKey != null && !apiKey.isBlank()) {

                message = message.replace(
                        apiKey,
                        "[REDACTED]"
                );
            }

            message = message
                    .replace('\r', ' ')
                    .replace('\n', ' ');

            if (message.length() > 500) {

                message =
                        message.substring(0, 500)
                                + "...";
            }

            description.append(": ")
                    .append(message);

        } else {

            description.append(
                    " (No exception message available)"
            );
        }

        Throwable cause = error.getCause();

        int depth = 0;

        while (cause != null
                && cause != error
                && depth < 5) {

            description.append(" | Cause: ")
                    .append(
                            cause.getClass().getName()
                    );

            cause = cause.getCause();

            depth++;
        }

        return description.toString();
    }

    // ==========================================
    // LANGUAGE DETECTION
    // ==========================================

    private boolean containsTelugu(String text) {

        return text.codePoints()
                .anyMatch(cp ->
                        cp >= 0x0C00
                                && cp <= 0x0C7F
                );
    }

    // ==========================================
    // PRONUNCIATION CORRECTIONS
    // ==========================================

    private String prepareSpeechText(
            String text,
            boolean telugu) {

        if (text == null || text.isBlank()) {
            return text;
        }

        String pronunciation = telugu
                ? TELUGU_NAME_PRONUNCIATION
                : ENGLISH_NAME_PRONUNCIATION;

        if (pronunciation.isBlank()) {
            return text;
        }

        String correctedText = text;

        if (!WRITTEN_NAME.isBlank()) {

            correctedText = Pattern.compile(
                    "(?<![\\p{L}\\p{M}])"
                            + Pattern.quote(WRITTEN_NAME)
                            + "(?![\\p{L}\\p{M}])",
                    Pattern.CASE_INSENSITIVE
                            | Pattern.UNICODE_CASE
            ).matcher(correctedText).replaceAll(
                    Matcher.quoteReplacement(pronunciation)
            );
        }

        if (telugu) {

            for (String alias : PersonalConfig.teluguAliases()) {

                correctedText = correctedText.replace(
                        alias,
                        pronunciation
                );
            }

            String teluguName = PersonalConfig.teluguName();

            if (!teluguName.isBlank()) {

                correctedText = correctedText.replace(
                        teluguName,
                        pronunciation
                );
            }
        }

        return correctedText;
    }

    // ==========================================
    // LOAD CONFIGURABLE CHARACTER LIMIT
    // ==========================================

    private long loadCharacterLimit() {

        String configuredLimit =
                System.getenv(
                        "MAX_SARVAM_CHARACTER_LIMIT"
                );

        if (configuredLimit == null
                || configuredLimit.isBlank()) {

            return DEFAULT_CHARACTER_LIMIT;
        }

        try {

            long limit = Long.parseLong(
                    configuredLimit.trim()
            );

            return Math.max(0L, limit);

        } catch (NumberFormatException e) {

            System.out.println(
                    "MAX: Invalid Sarvam character limit. "
                            + "Paid TTS disabled for safety."
            );

            return 0L;
        }
    }

    // ==========================================
    // READ PERSISTENT SARVAM USAGE
    // ==========================================

    private long readSarvamUsage() throws Exception {

        if (!Files.exists(USAGE_FILE)) {

            return 0L;
        }

        String content = Files.readString(
                USAGE_FILE,
                StandardCharsets.UTF_8
        ).trim();

        long usage = Long.parseLong(content);

        if (usage < 0) {

            throw new IllegalStateException(
                    "Invalid Sarvam usage data."
            );
        }

        return usage;
    }

    // ==========================================
    // SAVE PERSISTENT SARVAM USAGE
    // ==========================================

    private void saveSarvamUsage(
            long usage) throws Exception {

        Files.createDirectories(
                USAGE_FILE.getParent()
        );

        Path temporaryFile = Files.createTempFile(
                USAGE_FILE.getParent(),
                "sarvam_usage_",
                ".tmp"
        );

        try {

            Files.writeString(
                    temporaryFile,
                    Long.toString(usage),
                    StandardCharsets.UTF_8
            );

            Files.move(
                    temporaryFile,
                    USAGE_FILE,
                    StandardCopyOption.REPLACE_EXISTING
            );

        } finally {

            Files.deleteIfExists(
                    temporaryFile
            );
        }
    }

    // ==========================================
    // RESERVE PAID CHARACTER ALLOWANCE
    // ==========================================

    private boolean reserveSarvamCharacters(
            String text) {

        if (sarvamDisabledForSession
                || isShutdownRequested()) {

            return false;
        }

        try {

            long usedCharacters =
                    readSarvamUsage();

            long requestedCharacters =
                    text.codePointCount(
                            0,
                            text.length()
                    );

            long remainingCharacters =
                    Math.max(
                            0L,
                            sarvamCharacterLimit
                                    - usedCharacters
                    );

            if (requestedCharacters
                    > remainingCharacters) {

                System.out.println(
                        "MAX: Sarvam character allowance "
                                + "would be exceeded."
                );

                System.out.println(
                        "MAX: Using free Edge TTS."
                );

                return false;
            }

            long updatedUsage =
                    usedCharacters
                            + requestedCharacters;

            // Reserve before sending the request.
            // Prevent untracked paid requests.

            saveSarvamUsage(updatedUsage);

            System.out.println(
                    "MAX: Sarvam reserved characters: "
                            + requestedCharacters
            );

            System.out.println(
                    "MAX: Total reserved characters: "
                            + updatedUsage
                            + "/"
                            + sarvamCharacterLimit
            );

            return true;

        } catch (Exception e) {

            sarvamDisabledForSession = true;

            System.out.println(
                    "MAX: Sarvam usage tracking failed: "
                            + describeException(e)
            );

            System.out.println(
                    "MAX: Paid TTS disabled for safety."
            );

            return false;
        }
    }

    // ==========================================
    // CREATE LATEST AUDIO FILE PATH
    // ==========================================

    private Path createAudioFile(
            String extension) throws Exception {

        Files.createDirectories(AUDIO_FOLDER);

        return AUDIO_FOLDER.resolve(
                "latest_audio." + extension
        );
    }

    // ==========================================
    // REMOVE PREVIOUS AUDIO FORMAT
    // ==========================================

    private void cleanupPreviousAudio(
            Path currentAudio) {

        String previousFileName =

                currentAudio.getFileName()
                        .toString()
                        .endsWith(".wav")

                        ? "latest_audio.mp3"
                        : "latest_audio.wav";

        try {

            Files.deleteIfExists(
                    AUDIO_FOLDER.resolve(
                            previousFileName
                    )
            );

        } catch (Exception e) {

            System.out.println(
                    "MAX: Previous audio cleanup failed: "
                            + describeException(e)
            );
        }
    }

    // ==========================================
    // FREE SPEECH FOR SYSTEM ANNOUNCEMENTS
    // ==========================================

    public synchronized void speakFree(
            String text) {

        if (text == null
                || text.isBlank()
                || isShutdownRequested()) {

            return;
        }

        boolean telugu =
                containsTelugu(text);

        String speechText =
                prepareSpeechText(
                        text,
                        telugu
                );

        useEdgeFallback(
                speechText,
                telugu
        );
    }

    // ==========================================
    // MAIN TEXT-TO-SPEECH METHOD
    // ==========================================

    public synchronized void speak(
            String text) {

        if (text == null
                || text.isBlank()
                || isShutdownRequested()) {

            return;
        }

        boolean telugu =
                containsTelugu(text);

        String speechText =
                prepareSpeechText(
                        text,
                        telugu
                );

        // Edge is always the primary speech provider.

        Path audioFile;

        try {

            audioFile = generateEdgeWithRetry(
                    speechText,
                    telugu
            );

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();
            return;

        } catch (Exception e) {

            if (isShutdownRequested()
                    || Thread.currentThread().isInterrupted()) {
                return;
            }

            System.out.println(
                    "MAX: Edge generation attempts exhausted: "
                            + describeException(e)
            );

            if (telugu && Boolean.getBoolean(
                    "max.allowSarvamFallback")) {

                System.out.println(
                        "MAX: Activating emergency Sarvam Tarun backup."
                );

                speakUsingSarvamBackup(speechText);

            } else {

                System.out.println(
                        "MAX: Paid speech fallback not enabled."
                );
            }

            return;
        }

        // Playback failure must never trigger paid generation.

        try {

            checkShutdown();
            playUsingVlc(audioFile);

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

        } catch (Exception e) {

            if (!isShutdownRequested()) {

                System.out.println(
                        "MAX: Edge playback failed: "
                                + describeException(e)
                );
            }
        }
    }

    private void speakUsingSarvamBackup(
            String speechText) {

        if (isShutdownRequested()
                || Thread.currentThread().isInterrupted()) {
            return;
        }

        if (sarvamDisabledForSession) {

            System.out.println("MAX: Sarvam backup unavailable. No further retry.");

            return;
        }

        String apiKey =
                System.getenv(
                        "SARVAM_API_KEY"
                );

        if (apiKey == null
                || apiKey.isBlank()) {

            sarvamDisabledForSession = true;

            System.out.println(
                    "MAX: SARVAM_API_KEY not found."
            );

            System.out.println("MAX: Sarvam backup unavailable. No further retry.");

            return;
        }

        if (!reserveSarvamCharacters(
                speechText
        )) {

            System.out.println("MAX: Sarvam backup unavailable. No further retry.");

            return;
        }

        Path audioFile;

        String generationStage =
                "Preparing request";

        try {

            checkShutdown();

            ObjectNode requestBody =
                    mapper.createObjectNode();

            requestBody.put(
                    "text",
                    speechText
            );

            requestBody.put(
                    "language_code",
                    "te-IN"
            );

            requestBody.put(
                    "speaker",
                    TELUGU_VOICE
            );

            requestBody.put(
                    "model",
                    MODEL
            );

            requestBody.put(
                    "output_audio_codec",
                    "wav"
            );

            HttpRequest request =
                    HttpRequest.newBuilder()

                            .uri(
                                    URI.create(API_URL)
                            )

                            .timeout(
                                    Duration.ofSeconds(90)
                            )

                            .header(
                                    "Content-Type",
                                    "application/json"
                            )

                            .header(
                                    "api-subscription-key",
                                    apiKey
                            )

                            .POST(

                                    HttpRequest.BodyPublishers
                                            .ofString(

                                                    mapper.writeValueAsString(
                                                            requestBody
                                                    ),

                                                    StandardCharsets.UTF_8
                                            )
                            )

                            .build();

            checkShutdown();

            System.out.println(
                    "MAX: Provider: Sarvam AI"
            );

            System.out.println(
                    "MAX: Voice: " + TELUGU_VOICE
            );

            generationStage =
                    "Sending HTTP request";

            HttpResponse<String> response =
                    httpClient.send(

                            request,

                            HttpResponse.BodyHandlers
                                    .ofString(
                                            StandardCharsets.UTF_8
                                    )
                    );

            checkShutdown();

            generationStage =
                    "Checking HTTP response";

            int statusCode =
                    response.statusCode();

            System.out.println(
                    "MAX: Sarvam HTTP status: "
                            + statusCode
            );

            // Disable paid requests for the session
            // if credits are exhausted.

            if (isCreditsExhausted(
                    statusCode,
                    response.body()
            )) {

                sarvamDisabledForSession = true;

                System.out.println(
                        "MAX: Sarvam credits exhausted."
                );

                System.out.println("MAX: Sarvam backup unavailable. No further retry.");

                return;
            }

            // Authentication failure.

            if (statusCode == 401
                    || statusCode == 403) {

                sarvamDisabledForSession = true;

                System.out.println(
                        "MAX: Sarvam authentication failed."
                );

                System.out.println("MAX: Sarvam backup unavailable. No further retry.");

                return;
            }

            // Rate limits, server errors and
            // other unsuccessful responses.

            if (statusCode != 200) {

                System.out.println(
                        "MAX: Sarvam unavailable. "
                                + "No further retry."
                );

                System.out.println("MAX: Sarvam backup unavailable. No further retry.");

                return;
            }

            generationStage =
                    "Parsing audio response";

            JsonNode json =
                    mapper.readTree(
                            response.body()
                    );

            JsonNode audios =
                    json.get("audios");

            if (audios == null
                    || !audios.isArray()
                    || audios.isEmpty()
                    || audios.get(0)
                            .asText()
                            .isBlank()) {

                throw new IllegalStateException(
                        "Sarvam returned no valid audio."
                );
            }

            generationStage =
                    "Decoding audio";

            byte[] audioBytes =
                    Base64.getDecoder().decode(
                            audios.get(0).asText()
                    );

            if (audioBytes.length == 0) {

                throw new IllegalStateException(
                        "Sarvam returned empty audio."
                );
            }

            checkShutdown();

            generationStage =
                    "Saving generated audio";

            audioFile =
                    createAudioFile("wav");

            Path temporaryAudio =
                    Files.createTempFile(
                            AUDIO_FOLDER,
                            "sarvam_",
                            ".wav"
                    );

            try {

                Files.write(
                        temporaryAudio,
                        audioBytes
                );

                checkShutdown();

                Files.move(
                        temporaryAudio,
                        audioFile,
                        StandardCopyOption.REPLACE_EXISTING
                );

            } finally {

                Files.deleteIfExists(
                        temporaryAudio
                );
            }

            cleanupPreviousAudio(
                    audioFile
            );

            System.out.println(
                    "MAX: Sarvam audio generated."
            );

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            System.out.println(
                    "MAX: Sarvam request interrupted."
            );

            return;

        } catch (Exception e) {

            if (isShutdownRequested()) {

                return;
            }

            System.out.println(
                    "MAX: Sarvam generation failed during: "
                            + generationStage
            );

            System.out.println(
                    "MAX: Sarvam generation error: "
                            + describeException(e)
            );

            System.out.println(
                    "MAX: Emergency backup failed. "
                            + "No paid retry."
            );

            System.out.println("MAX: Sarvam backup unavailable. No further retry.");

            return;
        }

        // Playback remains separate.
        // Never regenerate paid audio if VLC fails.

        try {

            checkShutdown();

            playUsingVlc(
                    audioFile
            );

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            System.out.println(
                    "MAX: Playback interrupted."
            );

        } catch (Exception e) {

            if (!isShutdownRequested()) {

                System.out.println(
                        "MAX: Audio playback failed: "
                                + describeException(e)
                );

                System.out.println(
                        "MAX: Saved audio: "
                                + audioFile
                );
            }
        }
    }

    // ==========================================
    // DETECT EXHAUSTED SARVAM CREDITS
    // ==========================================

    private boolean isCreditsExhausted(
            int statusCode,
            String responseBody) {

        if (statusCode == 402) {

            return true;
        }

        if (responseBody == null
                || statusCode == 200) {

            return false;
        }

        String error =
                responseBody.toLowerCase(
                        Locale.ROOT
                );

        return error.contains(
                        "insufficient_credit"
                )

                || error.contains(
                        "insufficient credit"
                )

                || error.contains(
                        "credits exhausted"
                )

                || error.contains(
                        "credit balance"
                )

                || error.contains(
                        "no credits"
                )

                || error.contains(
                        "quota exceeded"
                )

                || error.contains(
                        "payment required"
                );
    }

    // ==========================================
    // EDGE TTS FALLBACK
    // ==========================================

    private void useEdgeFallback(
            String text,
            boolean telugu) {

        if (isShutdownRequested()) {

            return;
        }

        try {

            speakUsingEdge(
                    text,
                    telugu
            );

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            System.out.println(
                    "MAX: Edge TTS interrupted."
            );

        } catch (Exception e) {

            if (!isShutdownRequested()) {

                System.out.println(
                        "MAX: Edge TTS error: "
                                + describeException(e)
                );
            }
        }
    }

    // ==========================================
    // GENERATE FREE EDGE AUDIO
    // ==========================================

    private boolean preferBackupEnglishVoice = false;

    private void speakUsingEdge(
            String text,
            boolean telugu) throws Exception {

        Path audioFile = generateEdgeWithRetry(
                text,
                telugu
        );

        checkShutdown();
        playUsingVlc(audioFile);
    }

    private Path generateEdgeWithRetry(
            String text,
            boolean telugu) throws Exception {

        final int maxAttempts = 2;

        Path audioFile = null;

        long generationStart = System.nanoTime();

        for (int attempt = 1;
                attempt <= maxAttempts;
                attempt++) {

            checkShutdown();

            String selectedVoice;

            if (telugu) {

                selectedVoice = EDGE_TELUGU_VOICE;

            } else if (attempt == 1) {

                selectedVoice = preferBackupEnglishVoice
                        ? "en-US-GuyNeural"
                        : EDGE_ENGLISH_VOICE;

            } else {

                selectedVoice = preferBackupEnglishVoice
                        ? EDGE_ENGLISH_VOICE
                        : "en-US-GuyNeural";
            }

            System.out.println(
                    "MAX: Edge TTS attempt: "
                            + attempt + "/" + maxAttempts
            );

            try {

                audioFile = generateEdgeAudio(
                        text,
                        telugu,
                        selectedVoice
                );

                if (!telugu) {

                    preferBackupEnglishVoice =
                            "en-US-GuyNeural".equals(selectedVoice);
                }

                break;

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();

                throw e;

            } catch (Exception e) {

                checkShutdown();

                System.out.println(
                        "MAX: Edge generation failed: "
                                + describeException(e)
                );

                if (attempt >= maxAttempts) {
                    throw e;
                }

                if (telugu) {

                    System.out.println(
                            "MAX: Retrying Telugu voice in 2 seconds."
                    );

                    Thread.sleep(2000);

                } else {

                    System.out.println(
                            "MAX: Switching English voice immediately."
                    );
                }

                checkShutdown();
            }
        }

        if (audioFile == null) {

            throw new IllegalStateException(
                    "Edge TTS audio generation unsuccessful."
            );
        }

        checkShutdown();

        long generationMillis =
                TimeUnit.NANOSECONDS.toMillis(
                        System.nanoTime() - generationStart
                );

        System.out.println(
                "MAX: Edge audio ready in "
                        + generationMillis + " ms"
        );

        return audioFile;
    }

private Path generateEdgeAudio(
            String text,
            boolean telugu,
            String selectedVoice) throws Exception {

        checkShutdown();

        String edgeVoice =
                selectedVoice;

        System.out.println(
                "MAX: Provider: Microsoft Edge TTS"
        );

        System.out.println(
                "MAX: Voice: " + edgeVoice
        );

        Path audioFile =
                createAudioFile("mp3");

        Path textFile = null;

        Path logFile = null;

        Path temporaryAudio = null;

        Process edgeProcess = null;

        try {

            // UTF-8 input file prevents problems
            // with quotation marks and Telugu text.

            textFile = Files.createTempFile(
                    "max_edge_text_",
                    ".txt"
            );

            Files.writeString(
                    textFile,
                    text,
                    StandardCharsets.UTF_8
            );

            logFile = Files.createTempFile(
                    "max_edge_log_",
                    ".txt"
            );

            temporaryAudio =
                    Files.createTempFile(
                            AUDIO_FOLDER,
                            "edge_",
                            ".mp3"
                    );

            ProcessBuilder builder =
                    new ProcessBuilder(

                            EDGE_PYTHON,

                            Path.of(EDGE_PYTHON)
                                    .getParent()
                                    .getParent()
                                    .getParent()
                                    .resolve("max_edge_fast.py")
                                    .toString(),

                            edgeVoice,

                            textFile.toAbsolutePath()
                                    .toString(),

                            temporaryAudio.toAbsolutePath()
                                    .toString()
                    );

            builder.environment().put(
                    "PYTHONUTF8",
                    "1"
            );

            builder.environment().put(
                    "PYTHONIOENCODING",
                    "utf-8"
            );

            builder.redirectErrorStream(
                    true
            );

            builder.redirectOutput(
                    logFile.toFile()
            );

            edgeProcess =
                    startTrackedProcess(
                            builder,
                            true
                    );

            boolean completed =
                    edgeProcess.waitFor(

                            120,

                            TimeUnit.SECONDS
                    );

            checkShutdown();

            if (!completed) {

                throw new IllegalStateException(
                        "Edge TTS generation timed out."
                );
            }

            if (edgeProcess.exitValue() != 0) {

                String errorOutput =
                        Files.readString(

                                logFile,

                                StandardCharsets.UTF_8
                        );

                System.out.println(
                        "MAX: Edge TTS Python error details:"
                );

                System.out.println(errorOutput);

                throw new IllegalStateException(
                        "Edge TTS generation failed. Exit code: "
                                + edgeProcess.exitValue()
                );
            }

            if (!Files.exists(temporaryAudio)
                    || Files.size(temporaryAudio) == 0) {

                throw new IllegalStateException(
                        "Edge TTS returned no audio."
                );
            }

            checkShutdown();

            // Replace the previous MP3 only after
            // successful audio generation.

            Files.move(

                    temporaryAudio,

                    audioFile,

                    StandardCopyOption.REPLACE_EXISTING
            );

            cleanupPreviousAudio(
                    audioFile
            );

            System.out.println(
                    "MAX: Edge audio generated."
            );

        } finally {

            releaseTrackedProcess(
                    edgeProcess,
                    true
            );

            deleteTemporaryFile(
                    textFile
            );

            deleteTemporaryFile(
                    logFile
            );

            deleteTemporaryFile(
                    temporaryAudio
            );
        }

        checkShutdown();
        return audioFile;
    }

    // ==========================================
    // SAFE TEMPORARY FILE CLEANUP
    // ==========================================

    private void deleteTemporaryFile(
            Path file) {

        if (file == null) {

            return;
        }

        try {

            Files.deleteIfExists(
                    file
            );

        } catch (Exception e) {

            System.out.println(
                    "MAX: Temporary file cleanup failed: "
                            + describeException(e)
            );
        }
    }

    // ==========================================
    // SHARED VLC AUDIO PLAYBACK
    // ==========================================

    private void playUsingVlc(
            Path audioFile) throws Exception {

        checkShutdown();

        if (!Files.exists(audioFile)
                || Files.size(audioFile) == 0) {

            throw new IllegalStateException(
                    "Audio file is missing or empty."
            );
        }

        ProcessBuilder builder =
                new ProcessBuilder(

                        VLC_PATH,

                        "--intf",

                        "dummy",

                        "--no-one-instance",

                        "--no-loop",

                        "--no-repeat",

                        "--play-and-exit",

                        "--no-video",

                        audioFile.toAbsolutePath()
                                .toString()
                );

        builder.redirectErrorStream(
                true
        );

        builder.redirectOutput(
                ProcessBuilder.Redirect.DISCARD
        );

        Process player =
                startTrackedProcess(
                        builder,
                        false
                );

        try {

            System.out.println(
                    "MAX: Playing audio..."
            );

            boolean completed =
                    player.waitFor(

                            180,

                            TimeUnit.SECONDS
                    );

            checkShutdown();

            if (!completed) {

                throw new IllegalStateException(
                        "VLC playback timed out."
                );
            }

            if (player.exitValue() != 0) {

                throw new IllegalStateException(

                        "VLC playback failed. Exit code: "
                                + player.exitValue()
                );
            }

            System.out.println(
                    "MAX: Audio playback completed."
            );

        } finally {

            releaseTrackedProcess(
                    player,
                    false
            );
        }
    }

    // ==========================================
    // LEGACY COMPATIBILITY METHOD
    // ==========================================

    public void stopSpeaking() {

        // Spoken Stop functionality remains disabled.
        // Retained only for source compatibility.
    }
}
