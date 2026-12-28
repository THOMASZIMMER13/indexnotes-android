#!/usr/bin/env python3
"""A real update on the running emulator, from the buttons of the app to the version installed.

The APK given is an earlier version, signed with the release key. It must find the latest release
on GitHub by itself, show its news, download it and have Android install it.
Usage: update-test.py <earlier APK> <version expected> [home|settings]
home: the update shows up on the home screen by itself; settings: it is asked for there.
"""

import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APP = "fr.tzimmer.indexnotes"


def adb(*args):
    """What the command prints; nothing if the emulator, too slow, does not answer."""
    try:
        return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=180).stdout
    except subprocess.TimeoutExpired:
        print("No answer:", *args[:4])
        return ""


def installed():
    found = re.search(r"versionName=(.+)", adb("shell", "dumpsys", "package", APP))
    return found.group(1).strip() if found else None


def screen():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    try:
        return ET.fromstring(adb("exec-out", "cat", "/sdcard/ui.xml"))
    except ET.ParseError:
        return ET.Element("hierarchy")


def texts(root):
    return [t for n in root.iter("node") for t in (n.get("text"), n.get("content-desc")) if t]


def wait_for(pattern, seconds):
    """The node whose text matches, waited for."""
    end = time.time() + seconds
    root = ET.Element("hierarchy")
    while time.time() < end:
        root = screen()
        for node in root.iter("node"):
            if any(re.fullmatch(pattern, node.get(a) or "") for a in ("text", "content-desc")):
                return node
        time.sleep(1)
    print(f"Not found: {pattern}\nOn the screen: {texts(root)}")
    return None


def tap(node):
    left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
    adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def fail(why):
    print(why)
    print(adb("logcat", "-d", "-t", "150"))
    sys.exit(1)


def from_settings(expected):
    for step in ("Plus d'options", "Réglages"):
        node = wait_for(step, 20)
        if node is None:
            return None
        tap(node)
    for _ in range(8):
        node = wait_for("Rechercher une mise à jour", 3)
        if node is not None:
            break
        adb("shell", "input", "swipe", "540", "1700", "540", "1000", "600")
    else:
        return None
    tap(node)
    return wait_for(rf"Voir la version {re.escape(expected)}", 30)


def main():
    apk, expected = sys.argv[1], sys.argv[2]
    route = sys.argv[3] if len(sys.argv) > 3 else "home"
    # an app of the emulator that stops answering puts a window over everything
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    time.sleep(30)
    adb("uninstall", APP)
    print(adb("install", "-r", apk))
    print("Installed:", installed())
    if installed() in (None, expected):
        fail("The earlier version is not installed")

    # GitHub answers a limited number of requests per address, and the runners share theirs
    for attempt in range(6):
        adb("shell", "pm", "clear", APP)
        adb("shell", "appops", "set", APP, "REQUEST_INSTALL_PACKAGES", "allow")
        adb("shell", "am", "start", "-W", "-n", f"{APP}/{APP}.MainActivity")
        card = from_settings(expected) if route == "settings" else wait_for(rf"Mise à jour disponible, version {re.escape(expected)}", 45)
        if card is not None:
            break
        print("GitHub:", subprocess.run(["curl", "-s", "https://api.github.com/rate_limit"], capture_output=True, text=True).stdout[-200:])
        time.sleep(60)
    else:
        fail("The update was not found")
    print("Found from the", route)

    tap(card)
    install = wait_for("Installer", 20)
    if install is None:
        fail("The news are not shown")
    print("News:", texts(screen()))
    tap(install)

    # the question of Android, in the language of the emulator
    confirm = wait_for("(?i)update|install|mettre à jour|installer", 120)
    if confirm is None:
        fail("Android did not ask")
    print("Android asks:", texts(screen()))
    tap(confirm)

    end = time.time() + 90
    while installed() != expected and time.time() < end:
        time.sleep(2)
    if installed() != expected:
        fail(f"Still {installed()}")
    print("Updated to", installed())

    adb("logcat", "-c")
    adb("shell", "am", "start", "-W", "-n", f"{APP}/{APP}.MainActivity")
    time.sleep(8)
    if "FATAL EXCEPTION" in adb("logcat", "-d") or not adb("shell", "pidof", APP).strip():
        fail("The new version does not start")
    if any("Mise à jour disponible" in t for t in texts(screen())):
        fail("The update is still proposed")
    print("The new version starts, and proposes nothing more")


main()
