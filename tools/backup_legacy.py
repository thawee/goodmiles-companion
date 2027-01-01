#!/usr/bin/env python3
"""Copy an authorized, debuggable Companion 1.x installation to a new private file."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET

PACKAGE = "io.github.thawee.goodmiles.companion"
DOCUMENTS = ("trip-plan", "trip-queue", "ble-devices", "phone-van-logbook",
             "packing-checklist", "campsite-diary")
PREFERENCES = {
    "goodmiles_companion": {"ble_watch_enabled", "diesel_price_thb", "parked_pin", "trip_plan_dirty", "trip_queue"},
    "camp_insights": {"daily_water_litres", "overnight"},
}
LIMIT = 8 * 1024 * 1024


def preferences(data, allowed):
    result = {}
    for node in ET.fromstring(data):
        name = node.get("name")
        if name not in allowed:
            continue
        value = node.get("value") if node.tag != "string" else node.text
        if node.tag == "boolean" and value in ("true", "false"):
            result[name] = value == "true"
        elif node.tag == "float":
            result[name] = float(value)
        elif node.tag == "string" and value is not None:
            result[name] = value
        else:
            raise ValueError("Invalid preference " + name)
    return result


def backup(read):
    settings = {}
    for group, allowed in PREFERENCES.items():
        raw = read("shared_prefs/" + group + ".xml")
        if raw is not None:
            settings.update(preferences(raw, allowed))
    files = {}
    for stem in DOCUMENTS:
        name = stem + ".json"
        data = read("files/" + name)
        if data is None:
            data = read("files/" + name + ".previous")
            if data is not None:
                print("Using previous generation for", name)
        if data is not None:
            json.loads(data)
            files[name] = data.decode("utf-8")
    if "trip_queue" in settings:
        files.setdefault("trip-queue.json", settings.pop("trip_queue"))
    if not files and not settings:
        raise ValueError("No portable phone records found")
    body = json.dumps(dict(version=1, files=files, settings=settings), ensure_ascii=False, allow_nan=False)
    digest = hashlib.sha256(body.encode()).hexdigest()
    data = json.dumps(dict(payload=body, sha256=digest), ensure_ascii=False).encode()
    if len(data) > LIMIT:
        raise ValueError("Backup exceeds 8 MiB. Keep the old app installed.")
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    command = [os.environ.get("ADB", "adb"), "-s", args.serial, "shell", "-T", "run-as", PACKAGE]

    def read(path):
        # A missing file is normal. Permission, transport and run-as errors must abort the export.
        script = f"'if [ -f {path} ]; then cat {path}; else exit 44; fi'"
        result = subprocess.run([*command, "sh", "-c", script], stdout=subprocess.PIPE, timeout=30)
        if result.returncode == 44:
            return None
        result.check_returncode()
        return result.stdout

    data = backup(read)
    with os.fdopen(os.open(args.output, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600), "wb") as output:
        output.write(data)
    print("Private backup saved. Keep Companion 1.x installed until the import is verified.")


if __name__ == "__main__":
    main()
