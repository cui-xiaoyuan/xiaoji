"""Render synthetic PCM for SilentProbe on macOS. No playback or device access."""
from pathlib import Path
import subprocess
import tempfile

PROMPTS = (
    "大肥鱼", "大飞鱼", "大肥鱼，我是谁", "大，肥，鱼", "大肥余", "大肥雨",
    "打开音乐", "今天吃鱼", "待会儿下雨", "大飞机", "大范围", "大肥猫",
    "帮我记一下", "这是一个测试", "我是谁", "大肥鱼我是谁", "大肥鱼帮我记一下蓝色的杯子",
)
VOICES = (("Tingting", (140, 190, 240)), ("Meijia", (165, 215)))


def render(output):
    with tempfile.TemporaryDirectory() as work:
        source = Path(work) / "sample.aiff"
        for index, text in enumerate(PROMPTS):
            for voice, rates in VOICES:
                for rate in rates:
                    path = output / f"{index:02d}-{rate}.pcm"
                    subprocess.run(["say", "-v", voice, "-r", str(rate), "-o", str(source), text],
                                   check=True)
                    subprocess.run(["ffmpeg", "-v", "error", "-n", "-i", str(source),
                                    "-af", "adelay=500,apad=pad_dur=1", "-ar", "16000",
                                    "-ac", "1", "-f", "s16le", str(path)], check=True)
                    source.unlink()


if __name__ == "__main__":
    directory = Path(tempfile.mkdtemp(prefix="xiaoji-wake-"))
    render(directory)
    print(directory)
