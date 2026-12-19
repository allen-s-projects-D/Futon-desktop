#!/usr/bin/env python3
"""Launch Futon and inspect its live native GTK accessibility tree."""
from __future__ import annotations

import os
import signal
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

try:
    import pyatspi
except ImportError as error:
    print("python3-pyatspi is required for the live accessibility test.", file=sys.stderr)
    raise SystemExit(2) from error


def safe_name(node: object) -> str:
    try:
        return str(node.name or "").strip()
    except Exception:
        return ""


def safe_role(node: object) -> str:
    try:
        return str(node.getRoleName() or "").strip().lower()
    except Exception:
        return ""


def walk(node: object, depth: int, budget: list) -> None:
    if depth > 16 or budget[0] <= 0:
        return
    budget[0] -= 1
    name = safe_name(node)
    role = safe_role(node)
    if name or role:
        budget[1].append((name, role))
    try:
        child_count = min(int(node.childCount), 1000)
    except Exception:
        return
    for index in range(child_count):
        try:
            child = node.getChildAtIndex(index)
        except Exception:
            continue
        walk(child, depth + 1, budget)


def inspect_accessibility_tree() -> tuple[bool, str, list[tuple[str, str]]]:
    desktop = pyatspi.Registry.getDesktop(0)
    budget = [6000, []]
    walk(desktop, 0, budget)
    entries = budget[1]
    names = {name for name, _role in entries if name}
    has_window = any(
        "futon" in name.lower() and role in {"frame", "window", "application"}
        for name, role in entries
    )
    has_navigation = {"Home", "Library"}.issubset(names)
    has_named_controls = any(
        name and ("button" in role or role in {"text", "entry", "toggle button"})
        for name, role in entries
    )
    passed = has_window and has_navigation and has_named_controls
    details = (
        f"window={has_window}, navigation={has_navigation}, "
        f"namedControls={has_named_controls}, nodes={len(entries)}"
    )
    return passed, details, entries


def main() -> int:
    repository_root = Path(__file__).resolve().parents[2]
    environment = os.environ.copy()
    environment.update({
        "GDK_BACKEND": "x11",
        "GSK_RENDERER": "cairo",
        "GTK_A11Y": "atspi",
        "NO_AT_BRIDGE": "0",
    })

    with tempfile.TemporaryDirectory(prefix="futon-atspi-") as temporary:
        log_path = Path(temporary) / "futon.log"
        with log_path.open("w", encoding="utf-8") as log:
            process = subprocess.Popen(
                ["./gradlew", "--no-daemon", "--console=plain", "run"],
                cwd=repository_root,
                env=environment,
                stdout=log,
                stderr=subprocess.STDOUT,
                start_new_session=True,
            )
            try:
                ready = False
                ready_deadline = time.monotonic() + 90
                while time.monotonic() < ready_deadline:
                    if "GTK_NATIVE_UI_READY" in log_path.read_text(errors="replace"):
                        ready = True
                        break
                    if process.poll() is not None:
                        break
                    time.sleep(0.25)
                if not ready:
                    print(log_path.read_text(errors="replace")[-12000:], file=sys.stderr)
                    print("Futon did not start its native GTK application.", file=sys.stderr)
                    return 1

                last_details = "AT-SPI returned an empty tree."
                last_entries: list[tuple[str, str]] = []
                deadline = time.monotonic() + 12
                while time.monotonic() < deadline:
                    try:
                        passed, last_details, last_entries = inspect_accessibility_tree()
                        if passed:
                            print("PASS  Futon window is exposed through AT-SPI.")
                            print("PASS  Home and Library navigation labels are exposed.")
                            print("PASS  Named GTK controls are exposed through AT-SPI.")
                            print("AT-SPI inspection:", last_details)
                            orca = shutil.which("orca")
                            if orca is None:
                                print("Orca is required for the Orca AT-SPI integration check.", file=sys.stderr)
                                return 1
                            try:
                                orca_result = subprocess.run(
                                    [
                                        orca,
                                        "--disable=speech",
                                        "--disable=braille",
                                        "--list-apps",
                                    ],
                                    cwd=repository_root,
                                    env=environment,
                                    capture_output=True,
                                    text=True,
                                    timeout=20,
                                    check=False,
                                )
                            except (OSError, subprocess.TimeoutExpired) as error:
                                print(f"Orca AT-SPI enumeration failed: {error}", file=sys.stderr)
                                return 1
                            orca_output = (orca_result.stdout + "\n" + orca_result.stderr).strip()
                            if orca_result.returncode != 0 or "futon" not in orca_output.lower():
                                print(
                                    "Orca did not list Futon in its AT-SPI application registry.\n" + orca_output,
                                    file=sys.stderr,
                                )
                                return 1
                            print("PASS  Orca --list-apps discovers Futon through AT-SPI (speech and braille disabled).")
                            return 0
                    except Exception as error:
                        last_details = f"{type(error).__name__}: {error}"
                    time.sleep(0.3)

                print("AT-SPI inspection failed: " + last_details, file=sys.stderr)
                for name, role in last_entries[:100]:
                    print(f"  {role}: {name}", file=sys.stderr)
                print(log_path.read_text(errors="replace")[-8000:], file=sys.stderr)
                return 1
            finally:
                try:
                    os.killpg(process.pid, signal.SIGTERM)
                except ProcessLookupError:
                    pass
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    try:
                        os.killpg(process.pid, signal.SIGKILL)
                    except ProcessLookupError:
                        pass
                    process.wait(timeout=5)


if __name__ == "__main__":
    raise SystemExit(main())
