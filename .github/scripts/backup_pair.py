"""Append one verified APK and its matching signing key to its private source export."""
import os
import sys
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

archive_path, project, package, other_project = sys.argv[1:5]
directory = Path(os.environ["RUNNER_TEMP"])
version = os.environ["VERSION"]
prefix = project.upper().replace("-", "_")
password = os.environ[prefix + "_PASSWORD"]
if not password:
    raise ValueError("Missing password")
key = directory / "signing" / f"{project}.p12"
apk = directory / f"{project}-{version}.apk"
for file in (key, apk):
    if file.is_symlink() or not file.is_file() or not file.stat().st_size:
        raise ValueError(f"Missing signing key or APK for {project}")

notes = [
    "Храните этот архив в закрытом месте. Для обновления используйте тот же ключ.",
    "",
    f"{project} {version} ({package})",
    "PKCS12, RSA 4096, SHA256withRSA",
    f"alias = {project.lower()}",
    f"storePassword = {password}",
    f"keyPassword = {password}",
    f"{prefix}_KEYSTORE = абсолютный путь к signing/{key.name}",
    f"{prefix}_PASSWORD = пароль хранилища и ключа",
]

with ZipFile(archive_path, "a", compression=ZIP_DEFLATED) as archive:
    if project == "TJ-Launcher":
        archive.write(Path(project) / "app/build/outputs/mapping/release/mapping.txt", "r8/mapping.txt")
    archive.write(key, f"signing/{key.name}")
    archive.write(apk, apk.name)
    archive.writestr("signing/signing-info.txt", "\n".join(notes) + "\n")

with ZipFile(archive_path) as archive:
    if archive.testzip():
        raise ValueError("Corrupt private archive")
    names = archive.namelist()
    if any(info.flag_bits & 1 for info in archive.infolist()):
        raise ValueError("Expected an unencrypted ZIP")
    if any(name.startswith(f"{other_project}/") or other_project in name for name in names):
        raise ValueError(f"Cross-app contamination detected in {archive_path}")
    info_text = archive.read("signing/signing-info.txt").decode("utf-8")
    if other_project in info_text or other_project.upper().replace("-", "_") in info_text:
        raise ValueError(f"Foreign signing info detected in {archive_path}")
