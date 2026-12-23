"""Build the public update.json for one signed APK. Never reads or writes secrets."""
import hashlib
import json
import re
import sys
from pathlib import Path

project, package, apk, cert_file, repo, out_dir = sys.argv[1:]
gradle = Path(project, "app/build.gradle.kts").read_text()


def number(name):
    return int(re.search(rf"\b{name}\s*=\s*(\d+)", gradle)[1])


version = re.search(r'versionName\s*=\s*"([^"]+)"', gradle)[1]
code = number("versionCode")
min_sdk = number("minSdk")
cert = re.search(r"certificate SHA-256 digest:\s*([0-9a-fA-F]{64})", Path(cert_file).read_text())[1].lower()
notes = json.loads(Path(project, "release-notes.json").read_text())
assert version in notes, f"Missing release notes for {version}"
by_language = notes[version]
assert all(by_language.get(lang, "").strip() for lang in ("en", "ru", "tg")), "Notes are needed in en, ru and tg"
apk_path = Path(apk)
data = apk_path.read_bytes()
tag = f"v{version}"
manifest = {
    "schemaVersion": 1,
    "testOnly": False,
    "variant": "standard",
    "packageName": package,
    "versionName": version,
    "versionCode": code,
    "minSdk": min_sdk,
    "apkFileName": apk_path.name,
    "sizeBytes": len(data),
    "apkUrl": f"https://github.com/UMEDJON12/{repo}/releases/download/{tag}/{apk_path.name}",
    "sha256": hashlib.sha256(data).hexdigest(),
    "signingCertificateSha256": cert,
    # Single-string fallback for older readers. TJ Launcher selects its own translation at display time.
    "changelog": by_language["ru" if package == "com.tjlauncher.app" else "en"],
    "releaseNotesByLanguage": by_language,
}
out = Path(out_dir)
out.mkdir(parents=True, exist_ok=True)
(out / "update.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n")
print(tag)
