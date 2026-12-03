import asyncio
import sys
import time
from pathlib import Path

import edge_tts


async def main():
    if len(sys.argv) != 4:
        raise ValueError(
            "Usage: max_edge_fast.py voice input_file output_file"
        )

    voice = sys.argv[1]
    input_file = Path(sys.argv[2])
    output_file = Path(sys.argv[3])

    text = input_file.read_text(encoding="utf-8").strip()

    if not text:
        raise ValueError("Speech text is empty")

    start = time.perf_counter()

    communicate = edge_tts.Communicate(text, voice)

    first_audio = None
    total_bytes = 0

    with output_file.open("wb") as audio:

        async for chunk in communicate.stream():

            if chunk["type"] == "audio":

                if first_audio is None:
                    first_audio = time.perf_counter() - start

                    print(
                        f"First audio: {first_audio:.2f}s",
                        flush=True
                    )

                data = chunk["data"]

                audio.write(data)

                total_bytes += len(data)

    if total_bytes == 0:
        raise RuntimeError("Edge TTS returned no audio")

    print(
        f"Audio ready: {time.perf_counter() - start:.2f}s",
        flush=True
    )

    print(f"Audio bytes: {total_bytes}", flush=True)


if __name__ == "__main__":
    asyncio.run(main())
