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

from device import APP, adb, fail, installed, open_settings, prepare, screen, scroll_to, tap, texts, wait_for


def from_settings(expected):
    # since 0.3.5 the window first comes on the home screen: put off, then asked for in the settings
    later = wait_for("Plus tard", 25, quiet=True)
    if later is not None:
        tap(later)
        print("Put off on the home screen")
        time.sleep(2)
    if not open_settings():
        return None
    node = scroll_to("Rechercher une mise à jour")
    if node is None:
        return None
    tap(node)
    return proposal(rf"Voir la version {re.escape(expected)}", 30)


def proposal(button, seconds):
    """The button of the window that comes by itself; before 0.3.5, another button opened it."""
    # "Plus tard" is only in the window: the settings have other buttons named "Installer"
    node = wait_for(f"Plus tard|{button}", seconds)
    if node is None:
        return None
    if node.get("text") != "Plus tard":
        tap(node)
        if wait_for("Plus tard", 20) is None:
            return None
    # "Installer" until 0.3.5
    return wait_for("Mettre à jour|Installer", 20)


def main():
    apk, expected = sys.argv[1], sys.argv[2]
    route = sys.argv[3] if len(sys.argv) > 3 else "home"
    prepare(apk)
    if installed() in (None, expected):
        fail("The earlier version is not installed")

    # GitHub answers a limited number of requests per address, and the runners share theirs
    for attempt in range(6):
        adb("shell", "pm", "clear", APP)
        adb("shell", "appops", "set", APP, "REQUEST_INSTALL_PACKAGES", "allow")
        adb("shell", "am", "start", "-W", "-n", f"{APP}/{APP}.MainActivity")
        if route == "settings":
            install = from_settings(expected)
        else:
            install = proposal(rf"Mise à jour disponible, version {re.escape(expected)}", 45)
        if install is not None:
            break
        print("GitHub:", subprocess.run(["curl", "-s", "https://api.github.com/rate_limit"], capture_output=True, text=True).stdout[-200:])
        time.sleep(60)
    else:
        fail("The update was not found")
    print("Found from the", route)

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
    if any("Mise à jour disponible" in t or "Installer la version" in t or "Mettre à jour vers" in t for t in texts(screen())):
        fail("The update is still proposed")
    print("The new version starts, and proposes nothing more")


main()
