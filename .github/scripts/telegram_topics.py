"""Read-only check that each app has its own archive topic. Sends and changes nothing."""
import asyncio
import logging
import os
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from archive_telegram import destination  # noqa: E402
from telethon import TelegramClient  # noqa: E402
from telethon.sessions import StringSession  # noqa: E402


async def main():
    logging.disable(logging.CRITICAL)
    chat_id = int(os.environ["TG_ARCHIVE_CHAT_ID"])
    expected = {
        "TJ Launcher": int(os.environ["TG_ARCHIVE_TOPIC_ID_TJ_LAUNCHER"]),
        "Muslim TJ": int(os.environ["TG_ARCHIVE_TOPIC_ID_MUSLIM_TJ"]),
    }
    client = TelegramClient(
        StringSession(os.environ["TG_ARCHIVE_SESSION"]),
        int(os.environ["TG_ARCHIVE_API_ID"]), os.environ["TG_ARCHIVE_API_HASH"],
        receive_updates=False, connection_retries=2, request_retries=2,
    )
    try:
        await client.connect()
        if not await client.is_user_authorized():
            raise RuntimeError("Archive login expired")
        for title, topic_id in expected.items():
            await destination(client, chat_id, title, topic_id)
            print(f"Topic verified: {title}", flush=True)
    finally:
        await client.disconnect()


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except Exception as error:
        print(f"::error::Telegram topics check failed ({type(error).__name__})")
        sys.exit(1)
