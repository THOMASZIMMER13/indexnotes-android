"""What the real tests share: the screen of the running emulator, read and tapped like a user does."""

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


def installed(app=APP):
    found = re.search(r"versionName=(.+)", adb("shell", "dumpsys", "package", app))
    return found.group(1).strip() if found else None


def screen():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    try:
        return ET.fromstring(adb("exec-out", "cat", "/sdcard/ui.xml"))
    except ET.ParseError:
        return ET.Element("hierarchy")


def texts(root):
    return [t for n in root.iter("node") for t in (n.get("text"), n.get("content-desc")) if t]


def wait_for(pattern, seconds, quiet=False):
    """The node whose text matches, waited for."""
    end = time.time() + seconds
    root = ET.Element("hierarchy")
    while time.time() < end:
        root = screen()
        for node in root.iter("node"):
            if any(re.fullmatch(pattern, node.get(a) or "") for a in ("text", "content-desc")):
                return node
        time.sleep(1)
    if not quiet:
        print(f"Not found: {pattern}\nOn the screen: {texts(root)}")
    return None


def tap(node):
    left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
    adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def fail(why):
    print(why)
    print(adb("logcat", "-d", "-t", "150"))
    sys.exit(1)


def scroll_to(pattern, swipes=25):
    """The node, looked for further and further down."""
    for _ in range(swipes):
        node = wait_for(pattern, 3, quiet=True)
        if node is not None:
            return node
        adb("shell", "input", "swipe", "540", "1700", "540", "1100", "600")
    return wait_for(pattern, 3)


def open_settings():
    for step in ("Plus d'options", "Réglages"):
        node = wait_for(step, 30)
        if node is None:
            return False
        tap(node)
    return True


def prepare(apk):
    """The app alone, without its data, allowed to install others."""
    # an app of the emulator that stops answering puts a window over everything
    adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    time.sleep(30)
    adb("uninstall", APP)
    print(adb("install", "-r", apk))
    print("Installed:", installed())
