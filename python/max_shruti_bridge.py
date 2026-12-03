import os
import sys
import json
import time


# =============================================
# TARGETED HUGGING FACE WARNING FILTER
# =============================================

class WarningFilter:

    def __init__(self, original_stream):

        self.original_stream = original_stream
        self.pending = ""

    def write(self, message):

        self.pending += message

        while "\n" in self.pending:

            line, self.pending = self.pending.split(
                "\n", 1
            )

            self.write_filtered(line + "\n")

        return len(message)

    def write_filtered(self, message):

        cleaned = message.strip()

        if (
            "You are sending unauthenticated requests"
            in cleaned
            and "HF Hub" in cleaned
            and "HF_TOKEN" in cleaned
        ):

            return

        self.original_stream.write(message)

    def flush(self):

        if self.pending:

            self.write_filtered(self.pending)

            self.pending = ""

        self.original_stream.flush()

    def __getattr__(self, name):

        return getattr(self.original_stream, name)


# Install before importing external libraries.
sys.stderr = WarningFilter(sys.stderr)


import numpy as np
import sounddevice as sd

from cactus import Whistle
import hashlib

from huggingface_hub import hf_hub_download


# Telugu model loader adapted from Udgam Labs Shruti.
# Copyright 2026 Udgam Labs.
# Licensed under Apache License 2.0.
# Original repository: https://github.com/udgamlabs/shruti
# Original commit: 68a8d77e88e58ed1201cc20a9c4adc5d9750723f
# Modified for standalone Max AI Telugu model loading.

def model_path(name: str) -> str:

    if name != "telugu":
        raise ValueError("Max currently supports the Telugu Shruti model.")

    repo = "udgamlabs/shruti-telugu"

    filename = "shruti-telugu.cact"

    expected_sha256 = (
        "197166720f32163bc2102ebf9dc0374d51"
        "ec9928175649071da92d943cca0d9e"
    )

    path = hf_hub_download(
        repo_id=repo,
        filename=filename
    )

    digest = hashlib.sha256()

    with open(path, "rb") as model_file:

        for block in iter(
            lambda: model_file.read(1024 * 1024),
            b""
        ):
            digest.update(block)

    if digest.hexdigest() != expected_sha256:

        raise RuntimeError(
            "Shruti model checksum verification failed. "
            "The downloaded model does not match the expected release."
        )

    return path



# =============================================
# CONSOLE LOGGING CONFIGURATION
# =============================================

DEBUG_MODE = False


# Existing microphone configuration.
SAMPLE_RATE = 16000
CHANNELS = 1
# Use the default microphone unless explicitly configured.
device_override = os.getenv("MAX_MICROPHONE_DEVICE", "").strip()

DEVICE = int(device_override) if device_override else None
CHUNK_SIZE = 16000


# Dynamic recording configuration.
INITIAL_WAIT_SECONDS = 10.0
MAX_RECORD_SECONDS = 30.0
END_SILENCE_SECONDS = 1.0


# Existing calibrated silence detection settings.
FRAME_DURATION_MS = 30
SILENCE_THRESHOLD = 0.010
MIN_SPEECH_DURATION = 0.15


# Preserve audio around detected speech.
SPEECH_PADDING_SECONDS = 0.50


# Recognition vocabulary.
KEYWORDS = [
    "Hyderabad",
    "Python",
    "Java",
    "Selenium",
    "Eclipse",
    "Max",
    "Exit",
    "Max Exit",
    "I said Exit",
    "Please Exit",
    "Keyboard mode",
    "Keyboard mode on",
    "Switch to keyboard",
    "Voice mode",
    "Voice mode on",
    "Switch to voice",
    "Remember my name",
    "Favourite editor",
    "Gemini",
    "Sarvam",
    "Shruti",
    "FastAPI",
    "PostgreSQL",
    "Docker",
    "Artificial Intelligence",

    # Additional voice-mode commands.
    "Normal mode",
    "Back to normal mode",
    "Back to voice mode",
    "Switch to normal mode",
    "Resume voice mode",
]


# =============================================
# CONSOLE LOGGING
# =============================================

def log(message):

    print(
        message,
        file=sys.stderr,
        flush=True
    )


def debug_log(message):

    if DEBUG_MODE:

        log(message)


# =============================================
# JAVA-PYTHON JSON COMMUNICATION
# =============================================

def send_response(text="", status="success", error=None):

    response = {
        "text": text,
        "status": status
    }

    if error is not None:

        response["error"] = str(error)

    print(
        json.dumps(
            response,
            ensure_ascii=False
        ),
        flush=True
    )


# Split audio into chunks for Shruti.
def audio_chunks(audio):

    for start in range(
        0,
        len(audio),
        CHUNK_SIZE
    ):

        yield audio[start:start + CHUNK_SIZE]


# Calculate audio RMS.
def calculate_rms(audio):

    if len(audio) == 0:

        return 0.0

    return float(
        np.sqrt(
            np.mean(
                np.square(audio)
            )
        )
    )


# =============================================
# DYNAMIC MICROPHONE RECORDING
# =============================================

def record_until_silence():

    frame_size = int(
        SAMPLE_RATE * FRAME_DURATION_MS / 1000
    )

    frame_seconds = frame_size / SAMPLE_RATE

    audio_frames = []

    speech_started = False

    active_duration = 0.0

    silence_duration = 0.0

    recording_start = time.monotonic()

    speech_start_time = None

    debug_log(
        "Listening for speech..."
    )

    with sd.InputStream(
        samplerate=SAMPLE_RATE,
        channels=CHANNELS,
        dtype="float32",
        device=DEVICE,
        blocksize=frame_size
    ) as stream:

        recording_start = time.monotonic()

        while True:

            frame, overflowed = stream.read(
                frame_size
            )

            if overflowed:

                log(
                    "Warning: Microphone input overflow."
                )

            frame = frame.flatten().copy()

            if (
                len(frame) == 0
                or not np.all(
                    np.isfinite(frame)
                )
            ):

                raise RuntimeError(
                    "Invalid microphone audio frame."
                )

            audio_frames.append(frame)

            rms = calculate_rms(frame)

            current_time = time.monotonic()

            elapsed = (
                current_time - recording_start
            )

            # Detect active speech.
            if rms >= SILENCE_THRESHOLD:

                active_duration += frame_seconds

                silence_duration = 0.0

                # Confirm that speech has started.
                if (
                    not speech_started
                    and active_duration
                    >= MIN_SPEECH_DURATION
                ):

                    speech_started = True

                    speech_start_time = current_time

                    debug_log(
                        "Speech started."
                    )

            else:

                silence_duration += frame_seconds

                # Ignore isolated short background noises.
                if (
                    not speech_started
                    and silence_duration >= 0.30
                ):

                    active_duration = 0.0

            # Stop shortly after speech finishes.
            if (
                speech_started
                and silence_duration
                >= END_SILENCE_SECONDS
            ):

                debug_log(
                    "End of speech detected."
                )

                break

            # No speech within the initial waiting period.
            if (
                not speech_started
                and elapsed >= INITIAL_WAIT_SECONDS
            ):

                debug_log(
                    "No speech detected within "
                    "the waiting period."
                )

                return np.empty(
                    0,
                    dtype=np.float32
                )

            # Prevent unlimited recording.
            if (
                speech_started
                and speech_start_time is not None
                and (
                    current_time - speech_start_time
                ) >= MAX_RECORD_SECONDS
            ):

                log(
                    "Maximum speech recording "
                    "duration reached."
                )

                break

    if not audio_frames:

        return np.empty(
            0,
            dtype=np.float32
        )

    audio = np.concatenate(
        audio_frames
    )

    audio = np.ascontiguousarray(
        audio,
        dtype=np.float32
    )

    debug_log(
        f"Dynamic recording duration: "
        f"{len(audio) / SAMPLE_RATE:.2f} seconds"
    )

    return audio


# =============================================
# SPEECH ACTIVITY ANALYSIS
# =============================================

def analyze_speech(audio):

    frame_size = int(
        SAMPLE_RATE * FRAME_DURATION_MS / 1000
    )

    active_frames = []

    max_rms = 0.0

    for start in range(
        0,
        len(audio),
        frame_size
    ):

        frame = audio[start:start + frame_size]

        if len(frame) == 0:

            continue

        rms = calculate_rms(frame)

        max_rms = max(max_rms, rms)

        if rms >= SILENCE_THRESHOLD:

            active_frames.append(start)

    active_duration = (
        len(active_frames)
        * FRAME_DURATION_MS
        / 1000
    )

    debug_log(
        f"Maximum audio RMS: "
        f"{max_rms:.6f}"
    )

    debug_log(
        f"Active audio duration: "
        f"{active_duration:.2f} seconds"
    )

    # Reject weak background audio before recognition.
    MIN_PEAK_RMS = 0.050

    if max_rms < MIN_PEAK_RMS:

        debug_log(
            f"Background audio rejected: "
            f"peak RMS {max_rms:.6f} "
            f"is below {MIN_PEAK_RMS:.3f}"
        )

        return False, None, None

    if active_duration < MIN_SPEECH_DURATION:

        return False, None, None

    first_speech = active_frames[0]

    last_speech = min(
        len(audio),
        active_frames[-1] + frame_size
    )

    return True, first_speech, last_speech


# Remove unnecessary leading and trailing silence.
def trim_silence(
    audio,
    first_speech,
    last_speech
):

    padding_samples = int(
        SPEECH_PADDING_SECONDS * SAMPLE_RATE
    )

    start = max(
        0,
        first_speech - padding_samples
    )

    end = min(
        len(audio),
        last_speech + padding_samples
    )

    trimmed_audio = audio[start:end]

    original_duration = (
        len(audio) / SAMPLE_RATE
    )

    trimmed_duration = (
        len(trimmed_audio) / SAMPLE_RATE
    )

    debug_log(
        f"Original audio duration: "
        f"{original_duration:.2f} seconds"
    )

    debug_log(
        f"Trimmed audio duration: "
        f"{trimmed_duration:.2f} seconds"
    )

    return np.ascontiguousarray(
        trimmed_audio,
        dtype=np.float32
    )


# =============================================
# SHRUTI SPEECH RECOGNITION
# =============================================

def recognize_speech(model, audio):

    committed_text = []

    final_pending = ""

    for result in model.stream(
        audio_chunks(audio),
        keywords=KEYWORDS
    ):

        text = result.get(
            "text", ""
        ).strip()

        if text:

            committed_text.append(text)

        final_pending = result.get(
            "pending", ""
        ).strip()

    recognized_text = " ".join(
        committed_text
    ).strip()

    if final_pending:

        recognized_text = (
            recognized_text
            + " "
            + final_pending
        ).strip()

    # Remove unnecessary whitespace.
    recognized_text = " ".join(
        recognized_text.split()
    )

    return recognized_text


# =============================================
# MAIN JAVA-PYTHON BRIDGE
# =============================================

def main():

    log(
        "Loading Telugu Shruti model..."
    )

    # Initialize the existing Telugu model safely.
    try:
        model = Whistle(
            model_path("telugu")
        )

    except Exception as error:
        error_message = (
            f"Shruti initialization failed: "
            f"{type(error).__name__}: {error}"
        )

        log(error_message)

        for command in sys.stdin:
            command = command.strip().upper()

            if command == "EXIT":
                break

            if command == "LISTEN":
                send_response(
                    status="error",
                    error=error_message
                )
                break

        return

    log(
        "Shruti bridge is ready!"
    )

    for command in sys.stdin:

        command = command.strip().upper()

        # Close the Python bridge.
        if command == "EXIT":

            log(
                "Closing Shruti bridge..."
            )

            break

        # Ignore unsupported commands.
        if command != "LISTEN":

            continue

        try:

            # Record dynamically until speech finishes.
            audio = record_until_silence()

            # Ignore silent recordings.
            if len(audio) == 0:

                send_response()

                continue

            # Reject invalid recordings.
            if not np.all(
                np.isfinite(audio)
            ):

                log(
                    "Invalid audio recording."
                )

                send_response()

                continue

            # Detect actual speech activity.
            (
                speech_detected,
                first_speech,
                last_speech
            ) = analyze_speech(audio)

            if not speech_detected:

                debug_log(
                    "No speech detected. "
                    "Ignoring recording."
                )

                send_response()

                continue

            debug_log(
                "Speech activity detected."
            )

            # Remove unnecessary silence.
            audio = trim_silence(
                audio,
                first_speech,
                last_speech
            )

            debug_log(
                "Recognizing speech..."
            )

            recognition_start = time.monotonic()

            recognized_text = recognize_speech(
                model,
                audio
            )

            recognition_duration = (
                time.monotonic()
                - recognition_start
            )

            debug_log(
                f"Recognition completed in "
                f"{recognition_duration:.2f} seconds"
            )

            if not recognized_text:

                debug_log(
                    "No text recognized."
                )

                send_response()

                continue

            debug_log(
                f"Shruti recognized: "
                f"{recognized_text}"
            )

            # Return recognized text to Java.
            send_response(
                text=recognized_text
            )

        except Exception as error:

            log(
                f"Shruti recognition error: "
                f"{error}"
            )

            send_response(
                text="",
                status="error",
                error=error
            )


if __name__ == "__main__":

    main()