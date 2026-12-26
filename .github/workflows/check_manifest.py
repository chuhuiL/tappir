#!/usr/bin/env python3
"""Checks what the Android release really contains: its merged manifest, not the one in the source folder.

  ./gradlew :androidApp:processReleaseMainManifest && python3 .github/workflows/check_manifest.py androidApp
  ./gradlew :androidApp:processReleaseMainManifest -Ptappir.voice=true && python3 .github/workflows/check_manifest.py androidApp voice
"""
import pathlib
import sys
import xml.etree.ElementTree as ET

ANDROID = "{http://schemas.android.com/apk/res/android}"
COMPONENTS = ("activity", "activity-alias", "service", "receiver", "provider")
# Rights this app must never ask for, whichever library brings them along.
NEVER = {
    "READ_SMS", "RECEIVE_SMS", "SEND_SMS", "READ_CALL_LOG", "CALL_PHONE", "READ_CONTACTS", "ACCESS_FINE_LOCATION",
    "ACCESS_BACKGROUND_LOCATION", "REQUEST_INSTALL_PACKAGES", "BIND_NOTIFICATION_LISTENER_SERVICE", "READ_LOGS",
}
# What any app may open: the launcher icon, a shared text or file, and notes that only the system sends.
OPEN_TO_ALL = {"android.intent.action.MAIN", "android.intent.action.SEND", "android.intent.action.SEND_MULTIPLE"}


# The microphone comes with exactly these: a service that Android shows as "uses the microphone", and its Off button.
LISTENING = {"app.tappir.voice.VoiceService", "app.tappir.voice.VoiceOffReceiver"}


def components(root):
    return [node for tag in COMPONENTS for node in root.iter(tag)]


def full(name, package):
    return package + name if name.startswith(".") else name


def problems(release, debug, package, voice):
    app = release.find("application")
    if app.get(ANDROID + "debuggable") == "true":
        yield "the release is debuggable"
    if app.get(ANDROID + "allowBackup") != "false":
        yield "backups are on: settings and tasks would leave the phone"
    names = {full(node.get(ANDROID + "name"), package) for node in components(release)}
    if debug is not None:
        for node in components(debug):
            name = full(node.get(ANDROID + "name"), package)
            if name in names:
                yield f"{name} belongs to debug builds only"
    rights = [node.get(ANDROID + "name").rsplit(".", 1)[-1] for node in [*release.iter("uses-permission"), *release.iter("uses-permission-sdk-23")]]
    if ("RECORD_AUDIO" in rights) != voice:
        yield "it can't hear, although it was built with voice" if voice else "it asks for the microphone, although it was built without voice"
    for right in rights:
        if right in NEVER:
            yield f"it asks for {right}"
        if right == "RECORD_AUDIO" and not (LISTENING <= names and any("microphone" in s.get(ANDROID + "foregroundServiceType", "") for s in release.iter("service"))):
            yield "it can listen without the notification that says so"
    for node in components(release):
        if node.get(ANDROID + "permission") and "NOTIFICATION_LISTENER" in node.get(ANDROID + "permission"):
            yield "it reads notifications"
        if node.get(ANDROID + "exported") != "true" or node.get(ANDROID + "permission"):
            continue
        actions = {a.get(ANDROID + "name") for a in node.iter("action")}
        if not actions & OPEN_TO_ALL:
            yield f"any app can start {node.get(ANDROID + 'name')}"


def main(module, voice):
    module = pathlib.Path(module)
    found = sorted(module.glob("build/intermediates/merged_manifest/release/**/AndroidManifest.xml"))
    if len(found) != 1:
        sys.exit(f"Expected one merged release manifest, found {len(found)}. Run :androidApp:processReleaseMainManifest first.")
    release = ET.parse(found[0]).getroot()
    debug = module / "src/debug/AndroidManifest.xml"
    # Names in a source manifest are relative to the namespace, which the merged one has as its package.
    wrong = list(problems(release, ET.parse(debug).getroot() if debug.exists() else None, release.get("package"), voice))
    for line in wrong:
        print("::error::" + line)
    print("Release manifest with voice:" if voice else "Release manifest:", "NOT OK" if wrong else "ok", f"({len(components(release))} components)")
    return 1 if wrong else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], "voice" in sys.argv[2:]))
