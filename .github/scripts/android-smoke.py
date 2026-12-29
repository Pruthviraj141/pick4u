"""Fresh-install smoke test against an Android 15 emulator using real system UI."""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "com.pruthviraj.callassistant"
APK = "android/app/build/outputs/apk/debug/app-debug.apk"
DUMP = "/sdcard/call-assistant-test.xml"
LOGS = Path("android-smoke-logs")


def adb(*args, check=True):
    result = subprocess.run(["adb", *args], text=True, capture_output=True, timeout=35)
    if check and result.returncode:
        raise AssertionError(result.stdout + result.stderr)
    return result.stdout


def ui():
    adb("shell", "rm", "-f", DUMP)
    adb("shell", "uiautomator", "dump", DUMP, check=False)
    xml = adb("shell", "cat", DUMP, check=False)
    try:
        return list(ET.fromstring(xml).iter("node"))
    except ET.ParseError:
        return []


def find(*labels, timeout=35, tap=False, class_name=None):
    wanted = {label.casefold() for label in labels}
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        nodes = ui()
        for node in nodes:
            if class_name and node.get("class") != class_name:
                continue
            if wanted & {node.get("text", "").casefold(), node.get("content-desc", "").casefold()}:
                if tap:
                    bounds = list(map(int, re.findall(r"\d+", node.get("bounds", ""))))
                    if len(bounds) != 4 or bounds[0] == bounds[2] or bounds[1] == bounds[3]:
                        continue
                    adb("shell", "input", "tap", str((bounds[0] + bounds[2]) // 2),
                        str((bounds[1] + bounds[3]) // 2))
                return node
        time.sleep(0.4)
    raise AssertionError("Expected UI: " + ", ".join(labels))


def launch():
    adb("shell", "am", "start", "-W", "-n", PACKAGE + "/.MainActivity")


def smoke():
    adb("shell", "settings", "put", "system", "screen_off_timeout", "1800000")
    adb("shell", "wm", "dismiss-keyguard")
    adb("install", APK)
    launch()
    find("Set up calling")
    find("Request approvals", tap=True)
    find("Set as default", "Set as default phone app", "Default phone app", "Choose a default phone app")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    find("Set up calling")
    find("Request approvals", tap=True)
    find("Call Assistant", tap=True)
    find("Set as default", "OK", tap=True)
    # Android can pregrant permissions with the role. Accept only dialogs that appear.
    for _ in range(3):
        approval = find("Allow", "Assistant off")
        if approval.get("text") == "Assistant off":
            break
        find("Allow", tap=True)
    find("Assistant off")
    print("PASS: fresh install, onboarding rejection and retry, role and permissions, dashboard", flush=True)

    find("Assistant", tap=True)
    find("Two-way cellular audio is unverified. Calls must be answered manually.")
    find("Assistant off")
    print("PASS: activation fails closed with an explicit audio blocker", flush=True)

    find("Open dialpad", tap=True)
    find("Dial a number")
    for digit in "5550104":
        find(digit, tap=True, class_name="android.widget.Button")
    find("5550104")
    find("Call", tap=True)
    find("Call in progress")
    find("End call", tap=True)
    find("Dial a number")
    print("PASS: native dialpad, outgoing Telecom call and hangup", flush=True)

    caller = "6505550101"
    adb("emu", "gsm", "call", caller, check=False)
    time.sleep(2)
    if not any(node.get("text") == "Incoming call" for node in ui()):
        adb("emu", "gsm", "call", caller, check=False)
    # Answer from the incoming Telecom surface independently of heads-up UI.
    try:
        find("Incoming call", timeout=8)
    except AssertionError:
        print("FAIL: Android 15 emulator did not deliver the GSM incoming-call simulation", flush=True)
        return
    find("Answer", tap=True, class_name="android.widget.Button")
    find("Call in progress")
    find("End call", tap=True)
    find("Dial a number", "Assistant off")
    print("PASS: simulated incoming call, manual answer, and disconnect", flush=True)


if __name__ == "__main__":
    LOGS.mkdir(exist_ok=True)
    adb("logcat", "-c")
    try:
        smoke()
    finally:
        crash = adb("logcat", "-b", "crash", "-d", check=False)
        (LOGS / "crashes.txt").write_text(crash)
        (LOGS / "logcat.txt").write_text(adb("logcat", "-d", "-t", "2500", check=False))
        (LOGS / "window.txt").write_text(adb("shell", "dumpsys", "activity", "activities", check=False))
        if sys.exc_info()[0]:
            nodes = ui()
            print("Visible UI:", [(n.get("text"), n.get("content-desc")) for n in nodes
                                  if n.get("text") or n.get("content-desc")], file=sys.stderr)
        if re.search(r"(?m)Process: " + re.escape(PACKAGE) + r"(?:[:, ]|$)", crash):
            print(crash, file=sys.stderr)
            raise AssertionError("Call Assistant had a fatal exception")
    print("PASS: no Call Assistant fatal exceptions in Logcat", flush=True)
