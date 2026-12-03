# MAX AI Assistant

A multilingual, voice-enabled desktop AI assistant built using Java, Python, JavaFX and Google Gemini.

Max combines conversational AI, speech recognition, internet search, personal memory and natural voice responses in a Windows desktop application.

## Features

- Hands-free activation using the wake word Max.
- Continuous conversation without repeating the wake word.
- English, Telugu and mixed Telugu-English conversations.
- Google Gemini-powered conversational intelligence.
- Real-time internet search through Tavily.
- Weather information and local date/time awareness.
- Persistent personal memory.
- Configurable user identity and pronunciation.
- Edge TTS as the primary speech provider.
- Optional Sarvam AI emergency Telugu speech fallback.
- Local Sarvam character usage protection.
- Keyboard and voice interaction modes.
- JavaFX desktop interface with system tray integration.
- Background operation and graceful shutdown.
- Single-instance application protection.
- Adaptive response length and optimized voice generation.

## Technology Stack

| Layer | Technology |
|---|---|
| Core application | Java 21 |
| Desktop interface | JavaFX |
| Build system | Maven |
| Conversational AI | Google Gemini |
| Internet search | Tavily |
| Wake word detection | Vosk |
| Speech recognition | Shruti / Cactus Whistle |
| Primary text-to-speech | Microsoft Edge TTS |
| Emergency Telugu TTS | Sarvam AI |
| Audio playback | VLC |
| Python integration | Python 3.14.6 |
| Configuration | dotenv and Java Properties |
| JSON processing | Jackson |

## Architecture

```mermaid
flowchart TD
    A[Microphone] --> B[Vosk Wake Word Detection]
    B --> C[Shruti Speech Recognition]
    C --> D[Java Agent Loop]
    K[Keyboard Input] --> D
    D --> E[Intent Routing]
    E --> F[Google Gemini]
    E --> G[Tavily Search]
    E --> H[Local Services and Memory]
    G --> F
    F --> I[Response Processing]
    H --> I
    I --> J[Edge TTS]
    J -->|Telugu generation failure| S[Optional Sarvam Backup]
    J --> L[VLC Audio Playback]
    S --> L
    I --> M[JavaFX Desktop Interface]
```

## Project Structure

```text
JarvisAIAgent/
|-- src/main/java/com/jarvis/agent/
|   |-- api/
|   |-- config/
|   |-- core/
|   |-- service/
|   |-- ui/
|   `-- voice/
|-- python/
|   |-- max_shruti_bridge.py
|   |-- max_edge_fast.py
|   |-- requirements-shruti.txt
|   `-- requirements-edge.txt
|-- licenses/
|   `-- shruti/
|-- .env.example
|-- config.example.properties
|-- .gitignore
|-- pom.xml
|-- StartMax.bat
`-- README.md
```

## Prerequisites

- Windows 10 or Windows 11
- Java Development Kit 21
- Apache Maven
- Python 3.14.6
- VLC Media Player
- Working microphone and speakers
- Internet connection for cloud AI, search and online TTS
- Google Gemini API key

Tavily and Sarvam API keys are required only for their respective optional services.

## Setup

### 1. Configure API credentials

From the project directory, execute:

```powershell
Copy-Item .env.example .env
```

Open `.env` and enter your own API credentials.

Never commit the actual `.env` file.

### 2. Configure personalization

```powershell
Copy-Item config.example.properties config.local.properties
```

Enter your preferred name, pronunciation and form of address.

Restart Max after modifying personal configuration.

### 3. Configure Shruti speech recognition

```powershell
$shruti = "$env:USERPROFILE\ShrutiTest"

New-Item -ItemType Directory -Path $shruti -Force

python -m venv "$shruti\.venv"

& "$shruti\.venv\Scripts\python.exe" -m pip install -r python\requirements-shruti.txt

Copy-Item python\max_shruti_bridge.py "$shruti\max_shruti_bridge.py"
```

The Telugu Shruti model is resolved through Hugging Face and verified using SHA-256.

The initial model setup may require downloads.

The public script uses the default microphone. To override it:

```powershell
$env:MAX_MICROPHONE_DEVICE = "1"
```

Replace 1 with the appropriate input device index.

### 4. Configure Edge TTS

```powershell
$edge = "$env:USERPROFILE\EdgeTTSTest"

New-Item -ItemType Directory -Path $edge -Force

python -m venv "$edge\.venv"

& "$edge\.venv\Scripts\python.exe" -m pip install -r python\requirements-edge.txt

Copy-Item python\max_edge_fast.py "$edge\max_edge_fast.py"
```

### 5. Configure Vosk

Download the English wake-word recognition model from:

https://alphacephei.com/vosk/models

Download and extract the following English model:

- Model: vosk-model-small-en-us-0.15
- Download: https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip

Place the extracted vosk-model-small-en-us-0.15 directory in the project root, alongside pom.xml and StartMax.bat.

Model files are intentionally excluded from Git.

### 6. Build the application

```powershell
mvn clean package
```

The packaged application is generated at:

```text
target/MaxAI.jar
```

### 7. Launch Max

Run:

```powershell
.\StartMax.bat
```

Alternatively, launch the packaged JAR using Java 21.

## Advanced Configuration

The following Java system properties support custom installation paths:

| Property | Purpose |
|---|---|
| max.shruti.python | Shruti Python executable |
| max.shruti.directory | Shruti working directory |
| max.edge.python | Edge TTS Python executable |
| max.vlc.path | VLC executable |
| max.allowSarvamFallback | Enable or disable emergency Sarvam TTS |

The Edge TTS script should be located at the root of its Python environment's parent project directory, following the default directory structure.

To disable paid Sarvam fallback:

```powershell
java "-Dmax.allowSarvamFallback=false" -jar target\MaxAI.jar
```

## Voice Commands

| Command | Action |
|---|---|
| Max | Wake the assistant |
| Exit | Return to sleep mode |
| Keyboard mode | Switch to keyboard interaction |
| Voice mode | Resume voice interaction |
| What is my name? | Recall configured identity |
| Remember my favourite editor is Eclipse | Save a personal preference |
| What is Python? | Ask a general knowledge question |
| What is the weather in Hyderabad? | Request weather information |

After waking Max, continue speaking naturally without repeating the wake word.

## Privacy and Security

- API credentials are excluded from version control.
- Personal memory and configuration files remain local.
- Generated audio, model files and virtual environments are excluded.
- Public configuration templates contain no real credentials.
- Shruti model integrity is checked using SHA-256.
- Speech recognition uses local inference.
- Conversational AI, online search and online speech synthesis may transmit relevant data to their respective service providers.
- API usage remains subject to provider quotas, pricing and terms.

## Engineering Highlights

- Java and Python inter-process communication.
- Persistent speech recognition subprocess.
- JSON-based communication protocol.
- Multilingual conversational processing.
- Context-aware internet search routing.
- Asynchronous desktop application lifecycle management.
- Speech generation retry and fallback mechanisms.
- Local API usage protection.
- Configurable runtime paths and personalization.
- Maven-based application packaging.

## Current Status

Version 1 is a Windows-focused personal AI assistant and portfolio project.

The original application has been exercised in its development environment. Installation on a separate computer and the standalone public speech recognition script require additional runtime validation.

Speech recognition accuracy, response latency and cloud service availability may vary depending on hardware, network conditions and API quotas.

## Third-Party Acknowledgements

- Google Gemini
- Tavily
- Udgam Labs Shruti: https://github.com/udgamlabs/shruti
- Cactus Compute: https://cactuscompute.com
- Vosk: https://alphacephei.com/vosk/
- Edge TTS: https://github.com/rany2/edge-tts
- Sarvam AI
- VideoLAN VLC
- OpenJFX

The standalone Telugu model loader is adapted from the Apache-2.0 licensed Shruti project.

Original Shruti license and attribution files are included in licenses/shruti/.

Third-party components remain subject to their respective licenses.

---

MAX AI Assistant - A multilingual desktop AI engineering project.