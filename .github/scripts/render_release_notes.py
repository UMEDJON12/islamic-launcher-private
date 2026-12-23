"""Render the shared GitHub page from the same translations as the launcher."""
import json
import sys
from pathlib import Path

HEADINGS = (("tg", "Чӣ нав шуд"), ("ru", "Что нового"), ("en", "What's new"))


def render(manifest):
    notes = manifest["releaseNotesByLanguage"]
    sections = []
    for language, title in HEADINGS:
        text = notes[language].strip()
        if not text or len(text) > 8000:
            raise ValueError(f"Invalid release notes for {language}")
        sections.append(f"## {title}\n\n{text}")
    return "\n\n".join(sections)


if __name__ == "__main__":
    print(render(json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))))
