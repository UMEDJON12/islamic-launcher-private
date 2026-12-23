"""Upload the already verified release files to their dedicated Telegram forum topics."""
import asyncio
import html
import logging
import os
import re
import subprocess
import sys
from pathlib import Path
from zipfile import ZipFile

from telethon import TelegramClient, functions, types
from telethon.sessions import StringSession


def _check_zip(archive: Path, own_project: str, other_project: str):
    if archive.is_symlink() or not archive.is_file() or not archive.stat().st_size:
        raise ValueError(f"Invalid archive for {own_project}")
    with ZipFile(archive) as source:
        if not source.filelist or any(item.flag_bits & 1 for item in source.filelist):
            raise ValueError("Expected a plain unencrypted source ZIP")
        names = source.namelist()
        if not any(name.startswith(f"{own_project}/") for name in names):
            raise ValueError(f"Missing {own_project}/ in {archive.name}")
        if any(name.startswith(f"{other_project}/") or other_project in name for name in names):
            raise ValueError(f"Unexpected {other_project} files in {archive.name}")


def release_files():
    source_dir = Path(os.environ["SOURCE_DIR"])
    releases = []
    for project, other, title, expected_id in (
        ("TJ-Launcher", "Muslim-TJ", "TJ Launcher", 10),
        ("Muslim-TJ", "TJ-Launcher", "Muslim TJ", 23),
    ):
        prefix = project.upper().replace("-", "_")
        selected_version = os.environ[f"{prefix}_VERSION"]
        if not selected_version:
            continue
        topic_id = int(os.environ[f"TG_ARCHIVE_TOPIC_ID_{prefix}"])
        if topic_id != expected_id:
            raise RuntimeError("Unexpected archive topic ID")
        stem = f"{project}-{selected_version}"
        apk = Path(os.environ["RUNNER_TEMP"]) / f"{stem}.apk"
        archive = source_dir / f"{stem}-Full-Source-PRIVATE.zip"
        if apk.is_symlink() or not apk.is_file() or not apk.stat().st_size:
            raise ValueError("Invalid APK file")
        if version(apk) != selected_version:
            raise ValueError("Unexpected APK version")
        _check_zip(archive, project, other)
        releases.append((title, topic_id, selected_version, apk, archive))
    if not releases:
        raise ValueError("No applications selected")
    return releases


def version(apk):
    sdk = Path(os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
               or "/usr/local/lib/android/sdk")
    tools = list((sdk / "build-tools").glob("*/aapt2"))
    if os.getenv("BT"):
        tools.append(Path(os.environ["BT"]) / "aapt2")
    tools.append(Path("toolchain/sdk/android-15/aapt2"))
    aapt = next(path for path in tools if os.access(path, os.X_OK))
    badging = subprocess.check_output(
        [str(aapt), "dump", "badging", str(apk)], text=True,
        stderr=subprocess.DEVNULL, timeout=60, env={"PATH": os.environ["PATH"]},
    )
    package = next(line for line in badging.splitlines() if line.startswith("package:"))
    return re.search(r"\bversionName='([^']+)'", package)[1]


async def forum(client, chat_id):
    # A StringSession has no entity cache. Resolve the private peer via dialogs.
    async for dialog in client.iter_dialogs():
        if dialog.id == chat_id:
            group = dialog.entity
            break
    else:
        raise RuntimeError("Missing archive group")
    if not (group.megagroup and group.forum and not group.username and not group.usernames
            and group.title == "Сейф сборок UMEDJON" and group.admin_rights
            and group.admin_rights.other and not group.creator):
        raise RuntimeError("Unexpected forum")
    members = await client.get_participants(group, limit=3)
    if members.total != 2 or len(members) != 2 or not any(
        isinstance(m.participant, types.ChannelParticipantCreator) for m in members
    ):
        raise RuntimeError("Unexpected membership")
    return group


async def topics(client, group):
    result = await client(functions.messages.GetForumTopicsRequest(
        peer=group, offset_date=None, offset_id=0, offset_topic=0, limit=100))
    return [topic for topic in result.topics if isinstance(topic, types.ForumTopic)]


async def destination(client, chat_id, title, topic_id):
    """Return the forum when the open topic has exactly this id and title."""
    group = await forum(client, chat_id)
    found = [topic for topic in await topics(client, group) if topic.id == topic_id and topic.title == title]
    if topic_id <= 1 or len(found) != 1 or found[0].closed:
        raise RuntimeError("Unexpected archive topic")
    return group


async def main():
    logging.disable(logging.CRITICAL)
    chat_id = int(os.environ["TG_ARCHIVE_CHAT_ID"])
    releases = release_files()
    run = (f"{os.environ['GITHUB_SERVER_URL']}/{os.environ['GITHUB_REPOSITORY']}"
           f"/actions/runs/{os.environ['GITHUB_RUN_ID']}")
    client = TelegramClient(
        StringSession(os.environ["TG_ARCHIVE_SESSION"]),
        int(os.environ["TG_ARCHIVE_API_ID"]), os.environ["TG_ARCHIVE_API_HASH"],
        receive_updates=False, connection_retries=2, request_retries=2,
    )
    try:
        await client.connect()
        if not await client.is_user_authorized():
            raise RuntimeError("Archive login expired")
        sends = []
        for title, topic_id, app_version, apk, archive in releases:
            await destination(client, chat_id, title, topic_id)
            label = html.escape(f"{title} {app_version}")
            sends.append((apk, "application/vnd.android.package-archive", title, topic_id,
                          f'{label}\n<a href="{html.escape(run)}">Сборка на GitHub</a>'))
            sends.append((archive, "application/zip", title, topic_id,
                          f"{label} — исходный код и ключи"))
        for path, mime, title, topic_id, caption in sends:
            filename = path.name
            upload = await client.upload_file(str(path), file_name=filename)
            # Recheck access after the long upload, immediately before publishing.
            group = await destination(client, chat_id, title, topic_id)
            message = await client.send_file(
                group, upload, force_document=True, mime_type=mime,
                attributes=[types.DocumentAttributeFilename(filename)],
                caption=caption, parse_mode="html", reply_to=topic_id,
            )
            if not message or not message.document or message.document.size != path.stat().st_size:
                raise RuntimeError("File delivery not confirmed")
            print(f"Telegram delivery confirmed for {title} {path.suffix}", flush=True)
    finally:
        await client.disconnect()


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except Exception as error:
        # Never include RPC payloads, credentials, or session data in public logs.
        print(f"::warning::Telegram archive failed ({type(error).__name__})")
        sys.exit(1)
