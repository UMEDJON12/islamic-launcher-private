"""Upload the already published release files to the private Telegram forum."""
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


def release_files():
    if "VERIFIED_APK" in os.environ:
        apk = Path(os.environ["VERIFIED_APK"])
    else:
        apk, = Path(os.environ["APK_DIR"]).glob("*.apk")
    archive, = Path(os.environ["SOURCE_DIR"]).glob(
        os.environ.get("SOURCE_PATTERN", "*-Full-Source-PRIVATE.zip")
    )
    second = Path(os.environ["SECOND_APK"])
    if apk.suffix != ".apk" or second.suffix != ".apk":
        raise ValueError("Expected an APK")
    for path in (apk, second, archive):
        if path.is_symlink() or not path.is_file() or not path.stat().st_size:
            raise ValueError("Invalid release file")
    with ZipFile(archive) as source:
        if not source.filelist or any(item.flag_bits & 1 for item in source.filelist):
            raise ValueError("Expected a plain source ZIP")
    return apk, second, archive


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
    apk, second, archive = release_files()
    label = f"TJ Launcher {version(apk)}"
    source_caption = f"{label} и Muslim TJ — исходный код и ключи"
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
        launcher_title, muslim_title = "TJ Launcher", "Muslim TJ"
        topic_ids = {
            launcher_title: int(os.environ["TG_ARCHIVE_TOPIC_ID_TJ_LAUNCHER"]),
            muslim_title: int(os.environ["TG_ARCHIVE_TOPIC_ID_MUSLIM_TJ"]),
        }
        if len(set(topic_ids.values())) != 2:
            raise RuntimeError("Both apps need different archive topics")
        for title, topic_id in topic_ids.items():
            await destination(client, chat_id, title, topic_id)
        apk_type = "application/vnd.android.package-archive"
        sends = (
            (apk, apk_type, launcher_title, f'{html.escape(label)}\n<a href="{html.escape(run)}">Сборка на GitHub</a>'),
            (second, apk_type, muslim_title,
             f'Muslim TJ {html.escape(version(second))}\n<a href="{html.escape(run)}">Сборка на GitHub</a>'),
            (archive, "application/zip", launcher_title, html.escape(source_caption)),
            (archive, "application/zip", muslim_title, html.escape(source_caption)),
        )
        uploads = {}
        for path, mime, title, caption in sends:
            filename = path.name.replace("-full-source.zip", "-Full-Source-PRIVATE.zip")
            if path not in uploads:
                uploads[path] = await client.upload_file(str(path), file_name=filename)
            # Recheck access after the long upload, immediately before publishing.
            topic_id = topic_ids[title]
            group = await destination(client, chat_id, title, topic_id)
            message = await client.send_file(
                group, uploads[path], force_document=True, mime_type=mime,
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
