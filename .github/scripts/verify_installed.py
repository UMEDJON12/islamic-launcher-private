"""Run exclusively on an empty CI emulator. No signing credentials or user data."""
import os
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

HOME = "com.tjlauncher.app"
CENTER = "com.muslimtj.app"


def adb(*args):
    return subprocess.check_output(["adb", *map(str, args)], text=True, timeout=60).strip()


def shell(*args):
    return adb("shell", *args)


def ui():
    shell("uiautomator", "dump", "/data/local/tmp/screen.xml")
    root = ET.fromstring(adb("exec-out", "cat", "/data/local/tmp/screen.xml"))
    nodes = {}
    for node in root.iter("node"):
        x, y, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
        for field in ("text", "content-desc"):
            label = node.get(field)
            if label:
                nodes[label] = ((x + right) // 2, (y + bottom) // 2)
    return nodes


def find(label, nodes=None):
    nodes = ui() if nodes is None else nodes
    for name, position in nodes.items():
        if name.casefold() == label.casefold():
            return position
    raise AssertionError(f"Missing {label}: {list(nodes)[:45]}")


def tap(label, nodes=None):
    shell("input", "tap", *find(label, nodes))


def hold(label):
    point = find(label)
    shell("input", "swipe", *point, *point, 900)


def start(component):
    assert "Status: ok" in shell("am", "start", "-W", "-n", component)
    screen = ui()
    if "Skip setup" in screen:
        tap("Skip setup", screen)
        screen = ui()
    return screen


def check():
    assert os.getenv("GITHUB_ACTIONS") == "true" and adb("get-serialno").startswith("emulator-")
    print("Android API", shell("getprop", "ro.build.version.sdk"))
    shell("wm", "size", "1080x2400")
    shell("wm", "density", 320)
    shell("settings", "put", "secure", "show_ime_with_hard_keyboard", 0)
    for name in ("TJ-Launcher", "Muslim-TJ"):
        apk, = Path(".").glob(name + "-*.apk")
        assert "Success" in adb("install", "-r", apk)
    for package in (HOME, CENTER):
        assert shell("pm", "path", package).startswith("package:")
    print("PASS side-by-side installation")
    widgets = shell("pm", "query-receivers", "--brief", "-a", "android.appwidget.action.APPWIDGET_UPDATE", "--user", "0")
    for provider in ("Next", "Strip", "Clock", "Compact", "Detail"):
        assert CENTER + "/" + CENTER + ".widgets." + provider + "Widget" in widgets or CENTER + "/.widgets." + provider + "Widget" in widgets, (provider, widgets)
    print("PASS five registered widget providers")
    center = start(CENTER + "/.IslamicActivity")
    for title in ("Prayer schedule", "Dhikr", "Qibla compass", "Hijri calendar", "Moon and Hilal", "Settings"):
        find(title, center)
    tap("Settings", center)
    options = ui()
    for title in ("Prayer settings", "Locations", "Azan and alarms", "Automatic silence", "Reminders"):
        find(title, options)
    print("PASS center and prayer settings")
    shell("cmd", "notification", "allow_listener", HOME + "/.launcher.LauncherNotifications")
    home = start(HOME + "/.launcher.HomeActivity")
    tap("Launcher settings", home)
    tap("Accessibility")
    state = ui()
    find("Notification access · granted · service connected", state)
    print("PASS notification listener granted and connected")
    shell("input", "keyevent", "BACK")
    find("Launcher settings")
    shell("input", "keyevent", "BACK")
    tap("Open app drawer")
    hold("Muslim TJ")
    tap("Add to folder")
    tap("New folder")
    tap("Folder name")
    shell("input", "text", "Demo")
    tap("OK")
    screen = ui()
    if "App drawer options" in screen:
        shell("input", "keyevent", "BACK")
    tap("Folder Demo")
    hold("Muslim TJ")
    menu = ui()
    find("Remove from folder", menu)
    tap("Move to home screen", menu)
    screen = ui()
    find("Muslim TJ", screen)
    assert "Folder Demo" not in screen
    print("PASS long press, folder actions, move to home and remove empty folder")
    hold("Muslim TJ")
    tap("App info")
    screen = ui()
    find("Muslim TJ", screen)
    assert "com.android.settings" in shell("dumpsys", "activity", "activities").split("mResumedActivity")[-1][:650] or \
        "com.android.settings" in shell("dumpsys window | grep mCurrentFocus")
    print("PASS direct system app info")


if __name__ == "__main__":
    try:
        check()
    except Exception:
        print(shell("logcat -d -b crash -t 20"))
        raise
