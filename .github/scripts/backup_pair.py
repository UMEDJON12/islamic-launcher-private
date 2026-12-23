"""Append the two verified APKs and their matching keys to the private source export."""
import os
import sys
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

directory = Path(os.environ["RUNNER_TEMP"])
version = os.environ["VERSION"]
with ZipFile(sys.argv[1], "a", compression=ZIP_DEFLATED) as archive:
    notes = ["Храните этот архив в закрытом месте. Для обновления используйте тот же ключ."]
    for project, package in (("TJ-Launcher", "com.tjlauncher.app"), ("Muslim-TJ", "com.muslimtj.app")):
        prefix = project.upper().replace("-", "_")
        password = os.environ[prefix + "_PASSWORD"]
        if not password:
            raise ValueError("Missing password")
        key = directory / "signing" / (project + ".p12")
        apk = directory / f"{project}-{version}.apk"
        for file in (key, apk):
            if file.is_symlink() or not file.is_file() or not file.stat().st_size:
                raise ValueError("Missing signing key or APK")
        archive.write(key, "signing/" + key.name)
        archive.write(apk, apk.name)
        notes.extend(["", f"{project} {version} ({package})", "PKCS12, RSA 4096, SHA256withRSA",
                      f"alias = {project.lower()}", f"storePassword = {password}", f"keyPassword = {password}",
                      f"{prefix}_KEYSTORE = абсолютный путь к signing/{key.name}",
                      f"{prefix}_PASSWORD = пароль хранилища и ключа"])
    archive.writestr("signing/signing-info.txt", "\n".join(notes) + "\n")
with ZipFile(sys.argv[1]) as archive:
    if archive.testzip():
        raise ValueError("Corrupt private archive")
