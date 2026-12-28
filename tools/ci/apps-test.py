#!/usr/bin/env python3
"""The other apps really installed on the running emulator, from the buttons of « À propos ».

The APK must be signed with the release key, as published. Usage: apps-test.py <APK>
"""

import sys
import time

from device import APP, adb, fail, installed, open_settings, prepare, screen, scroll_to, tap, texts, wait_for

APPS = {
    "XFiles": "io.github.thomaszimmer13.xfiles",
    "Lisio": "org.grakovne.lissen.access.preview",
    "JellyAccess": "com.tzimmer.jellyaccess",
}


def main():
    prepare(sys.argv[1])
    adb("shell", "appops", "set", APP, "REQUEST_INSTALL_PACKAGES", "allow")
    for name, package in APPS.items():
        adb("uninstall", package)
        # from the start each time: Android keeps its window over the app after an installation
        adb("shell", "am", "force-stop", APP)
        adb("shell", "am", "start", "-W", "-n", f"{APP}/{APP}.MainActivity")
        if not open_settings():
            fail("The settings do not open")
        button = scroll_to(f"Installer, {name}")
        if button is None:
            fail(f"{name} is not proposed")
        tap(button)
        if wait_for(f"Installer {name} \\?", 40) is None:
            fail(f"Nothing asked before downloading {name}")
        print("Asked:", [t for t in texts(screen()) if "Téléchargement" in t])
        tap(wait_for("Installer", 10))
        # the question of Android, in the language of the emulator
        confirm = wait_for("(?i)install|update", 240)
        if confirm is None:
            fail(f"Android did not ask about {name}")
        print("Android asks:", texts(screen()))
        tap(confirm)
        end = time.time() + 180
        while installed(package) is None and time.time() < end:
            time.sleep(3)
        if installed(package) is None:
            fail(f"{name} is not installed")
        print(f"{name} installed:", installed(package))
        adb("shell", "am", "start", "-W", "-n", f"{APP}/{APP}.MainActivity")
        if scroll_to(f"Ouvrir, {name}", 5) is None:
            fail(f"{name} is not shown as installed")
        print(f"{name} can be opened from the app")


main()
