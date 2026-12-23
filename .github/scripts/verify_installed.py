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


def ui(compressed=False):
    # Plain dump explicitly includes views marked unimportant for accessibility.
    flags = ["--compressed"] if compressed else []
    path = "/data/local/tmp/screen.xml"
    shell("rm", "-f", path)
    status = shell("uiautomator", "dump", *flags, path)
    if "dumped to" not in status:
        # An in-progress window transition can leave UiAutomation with no root.
        status = shell("uiautomator", "dump", *flags, path)
        assert "dumped to" in status, status
    root = ET.fromstring(adb("exec-out", "cat", path))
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
    # Start with the same base intent as LauncherApps.startMainActivity. A bare
    # explicit intent can leave a second copy underneath the launcher entry.
    assert "Status: ok" in shell("am", "start", "-W", "-a", "android.intent.action.MAIN",
                                 "-c", "android.intent.category.LAUNCHER", "-n", component)
    screen = ui()
    if "Skip setup" in screen:
        tap("Skip setup", screen)
        screen = ui()
    return screen


def back():
    shell("input", "keyevent", "BACK")
    return ui()


def check_drawer():
    tap("Open app drawer")
    screen = ui(compressed=True)
    find("App drawer options", screen)
    assert "Open app drawer" not in screen, screen
    home = back()
    find("Open app drawer", home)
    assert "App drawer options" not in home
    shell("input", "swipe", 540, 2030, 540, 820, 260)
    screen = ui()
    find("App drawer options", screen)
    tap("Search apps", screen)
    shell("input", "text", "zzzzzzz")
    find("No matches")
    home = back()
    if "App drawer options" in home:  # Some IMEs consume the first Back.
        home = back()
    tap("Open app drawer", home)
    screen = ui(compressed=True)
    find("Muslim TJ", screen)
    assert "Open app drawer" not in screen and "zzzzzzz" not in screen, screen
    log = shell("logcat -d -s TJHomePerf:I")
    print(log)
    assert log.count("Drawer cached=true") >= 2
    print("PASS repeated drawer, gesture, cleared query and isolated accessibility tree")


def check_returns():
    shell("cmd", "package", "set-home-activity", HOME + "/.launcher.HomeActivity")
    shell("input", "keyevent", "HOME")
    home = ui()
    tap("Page 1 of 1", home)
    tap("Add a page")
    tap("Page 2 of 2")
    tap("Add to home")
    tap("Widget")
    tap("Search apps and widgets")
    shell("input", "text", "Muslim")
    widgets = ui()
    label = next((key for key in widgets if "Next prayer" in key), None)
    assert label, widgets
    tap(label, widgets)
    options = ui()
    if "Save widget" not in options:
        confirm = next((name for name in options if name.casefold() in
                        {"create", "allow", "add", "bind", "ok", "add widget", "create widget"}), None)
        assert confirm, options
        tap(confirm, options)
        options = ui()
        # Android briefly resumes the host between bind and configure.
        if "Open app drawer" in options:
            options = ui()
    tap("Save widget", options)
    home = ui()
    find("Next prayer", home)
    pid = shell("pidof", HOME)
    shell("logcat", "-b", "main", "-c")
    times = []
    for key in ("BACK", "HOME"):
        tap("Open app drawer", home)
        tap("Muslim TJ", ui(compressed=True))
        find("Prayer schedule")
        print("Testing", key, "from", shell("dumpsys window | grep mCurrentFocus"))
        times.append((key, shell("date +%H:%M:%S.%3N")))
        shell("input", "keyevent", key)
        home = ui()
        find("Page 2 of 2", home)
        find("Next prayer", home)
        assert "App drawer options" not in home
        assert pid == shell("pidof", HOME)
    shell("input", "keyevent", "APP_SWITCH")
    ui()
    times.append(("RECENTS", shell("date +%H:%M:%S.%3N")))
    shell("input", "keyevent", "HOME")
    home = ui()
    find("Next prayer", home)
    assert pid == shell("pidof", HOME)
    print(shell("logcat -d -s TJHomePerf:I"))
    print("PASS widget, page, Back, Home and Recents")
    return times


def check_swipes():
    find("Page 2 of 2")
    for start, end, page in [(105, 975, 1), (975, 105, 2)]:
        shell("input", "swipe", start, 970, end, 970, 450)
        label = f"Page {page} of 2"
        result = ui(compressed=True)
        # The page indicator is updated by ViewPager2.onPageSelected.
        if label not in result:
            result = ui(compressed=True)
        find(label, result)
    print("PASS horizontal navigation both ways")


def launcher_settings():
    tap("Launcher settings")
    settings = ui()
    if "Open app drawer" in settings:
        # The initial dock may be replaced as the first inventory is applied.
        tap("Launcher settings", settings)
        settings = ui()
    find("Accessibility", settings)
    return settings


def check_diagnostics(times):
    tap("Diagnostics", launcher_settings())
    tap("Save log to Downloads")
    find("Share log")
    report = shell("cat '/sdcard/Download/TJ Launcher'/TJLauncher-diag-*.txt")
    assert "listener=true" in report
    events = report.split("[events]")[-1]
    assert "Drawer cached=true" in events
    delays = [int(m) for m in re.findall(r"delayMs=(\d+) screen=HomeActivity", events)]
    print("PASS diagnostic export, listener=true",
          "HomeActivity.saveState:", events.count("HomeActivity saveState"),
          "HomeActivity delays above 150 ms:", delays)
    print("Return key timestamps:", times)
    for line in events.splitlines():
        if re.search(r"\[(mainMonitor|Home)\]|\[Activity\] HomeActivity ", line):
            print(line[:160])
    if any(ms > 200 for ms in delays):
        print("::warning::Main thread delay above 200 ms during emulator testing")


def check_profile():
    settings = launcher_settings()
    if "Backup and reset" not in settings:
        shell("input", "swipe", 520, 1900, 520, 450, 350)
        settings = ui()
    tap("Backup and reset", settings)
    tap("Export profile")
    tap("Save")
    tap("Import profile")
    picker = ui()
    if not any(name.startswith("TJ-Launcher-profile") for name in picker):
        tap("Show roots", picker)
        tap("Downloads")
        picker = ui()
    profile = next((name for name in picker if name.startswith("TJ-Launcher-profile")), None)
    assert profile, picker
    tap(profile, picker)
    tap("OK")
    find("Undo last import")
    print("PASS export and reimport of JSON profile")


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
    back()
    shell("am", "force-stop", CENTER)  # End the independent test task before widget setup.
    shell("cmd", "notification", "allow_listener", HOME + "/.launcher.LauncherNotifications")
    start(HOME + "/.launcher.HomeActivity")
    tap("Accessibility", launcher_settings())
    state = ui()
    find("Notification access · granted · service connected", state)
    print("PASS notification listener granted and connected")
    shell("input", "keyevent", "BACK")
    tap("App updates")
    find("Notify about new versions")
    assert "UpdateManager$UpdateJob" in shell("dumpsys", "jobscheduler", HOME)
    print("PASS updates screen, notification switch and scheduled update job")
    tap("Diagnostics", back())
    tap("Enable diagnostics")
    back()
    back()
    check_drawer()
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
    back()
    check_profile()
    back()
    back()
    times = check_returns()
    check_diagnostics(times)
    back()
    back()
    check_swipes()
    assert "Process: " + HOME + "," not in shell("logcat -d -b crash")


if __name__ == "__main__":
    try:
        check()
    except Exception:
        print(shell("logcat -d -s TJHomePerf:I"))
        print(shell("logcat -d -b crash -t 20"))
        raise
