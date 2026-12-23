"""Create the per-app forum topics and, when asked, remove the retired topic."""
import asyncio
import logging
import os
import random
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from archive_telegram import forum, topics  # noqa: E402
from telethon import TelegramClient, functions  # noqa: E402
from telethon.sessions import StringSession  # noqa: E402

NEW = ("TJ Launcher", "Muslim TJ")
OLD = "Исламский лаунчер"


async def main():
    logging.disable(logging.CRITICAL)
    chat_id = int(os.environ["TG_ARCHIVE_CHAT_ID"])
    client = TelegramClient(
        StringSession(os.environ["TG_ARCHIVE_SESSION"]),
        int(os.environ["TG_ARCHIVE_API_ID"]), os.environ["TG_ARCHIVE_API_HASH"],
        receive_updates=False, connection_retries=2, request_retries=2,
    )
    try:
        await client.connect()
        if not await client.is_user_authorized():
            raise RuntimeError("Archive login expired")
        group = await forum(client, chat_id)
        names = {topic.title for topic in await topics(client, group)}
        for title in NEW:
            if title in names:
                print(f"Topic exists: {title}", flush=True)
                continue
            await client(functions.channels.CreateForumTopicRequest(
                channel=group, title=title, random_id=random.randrange(1 << 62)))
            print(f"Topic created: {title}", flush=True)
        if os.environ.get("DELETE_OLD") == "true":
            names = {topic.title for topic in await topics(client, group)}
            if not set(NEW) <= names:
                raise RuntimeError("New topics are missing; the old topic is kept")
            old = [t for t in await topics(client, group) if t.title == OLD and t.id > 1]
            if len(old) != 1 or old[0].id != int(os.environ["TG_ARCHIVE_TOPIC_ID"]):
                raise RuntimeError("Retired topic does not match the saved id; nothing deleted")
            while True:
                done = await client(functions.messages.DeleteTopicHistoryRequest(peer=group, top_msg_id=old[0].id))
                if not getattr(done, "offset", 0):
                    break
            print("Retired topic deleted", flush=True)
    finally:
        await client.disconnect()


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except Exception as error:
        print(f"::error::Telegram topics failed ({type(error).__name__})")
        sys.exit(1)
