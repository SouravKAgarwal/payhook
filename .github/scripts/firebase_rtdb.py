#!/usr/bin/env python3
"""Release metadata, APK badging verification, and Firebase RTDB update helper."""

from __future__ import annotations

import base64
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.parse
import urllib.request
from collections.abc import Mapping
from pathlib import Path


DEFAULT_FIREBASE_DB_URL = (
    "https://payhook-shared-20261203-default-rtdb.asia-southeast1.firebasedatabase.app"
)


def _resolved_db_url() -> str:
    return (os.environ.get("FIREBASE_DB_URL", "").strip() or DEFAULT_FIREBASE_DB_URL).rstrip("/")


def _b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _single_line(value: str) -> str:
    return re.sub(r"[\r\n]+", " ", value).strip()


def _append_github_file(env_var: str, pairs: dict[str, object]) -> None:
    target = os.environ.get(env_var, "").strip()
    if not target:
        return
    with open(target, "a", encoding="utf-8") as fh:
        for key, val in pairs.items():
            fh.write(f"{key}={_single_line(str(val))}\n")


def get_firebase_token(sa_json: str) -> str:
    """Mints an OAuth 2.0 access token from a Firebase service account JSON string."""
    sa = json.loads(sa_json)
    now = int(time.time())
    header = _b64url(json.dumps({"alg": "RS256", "typ": "JWT"}).encode("utf-8"))
    claims = _b64url(
        json.dumps(
            {
                "iss": sa["client_email"],
                "scope": (
                    "https://www.googleapis.com/auth/firebase.database "
                    "https://www.googleapis.com/auth/userinfo.email"
                ),
                "aud": "https://oauth2.googleapis.com/token",
                "iat": now,
                "exp": now + 3600,
            }
        ).encode("utf-8")
    )
    signing_input = f"{header}.{claims}".encode("utf-8")

    with tempfile.NamedTemporaryFile("w", encoding="utf-8", delete=False) as kf:
        kf.write(sa["private_key"])
        key_path = kf.name

    try:
        os.chmod(key_path, 0o600)
        sig = subprocess.check_output(
            ["openssl", "dgst", "-sha256", "-sign", key_path],
            input=signing_input,
        )
    finally:
        if os.path.exists(key_path):
            os.unlink(key_path)

    jwt_token = f"{header}.{claims}.{_b64url(sig)}"
    body = urllib.parse.urlencode(
        {
            "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
            "assertion": jwt_token,
        }
    ).encode("utf-8")
    req = urllib.request.Request("https://oauth2.googleapis.com/token", data=body)
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.loads(resp.read().decode("utf-8"))["access_token"]


def _read_gradle_version_code(gradle_path: Path) -> int:
    text = gradle_path.read_text(encoding="utf-8")
    match = re.search(r"versionCode\s*=\s*(?:ciVersionCode\s*\?:\s*)?(\d+)", text)
    return int(match.group(1)) if match else 100


def _read_rtdb_latest_version_code(db_url: str, sa_json: str) -> int:
    if not db_url:
        return 0
    headers: dict[str, str] = {}
    if sa_json:
        try:
            headers["Authorization"] = f"Bearer {get_firebase_token(sa_json)}"
        except Exception as exc:
            print(f"::warning::Could not obtain Firebase auth token for RTDB version read: {exc}")
    try:
        req = urllib.request.Request(
            f"{db_url.rstrip('/')}/app_config/update/latestVersionCode.json",
            headers=headers,
        )
        with urllib.request.urlopen(req, timeout=15) as resp:
            val = json.loads(resp.read().decode("utf-8"))
            return val if isinstance(val, int) else 0
    except Exception as exc:
        print(f"::warning::Could not read existing RTDB versionCode: {exc}")
        return 0


def cmd_resolve_meta() -> None:
    ref_name = os.environ.get("GITHUB_REF_NAME", "")
    raw_vn = os.environ.get("INPUT_VERSION_NAME", "").strip() or ref_name
    version_name = raw_vn[1:] if raw_vn.startswith("v") else raw_vn
    if not version_name:
        version_name = "1.1.000"

    gradle_vc = _read_gradle_version_code(Path("app/build.gradle.kts"))
    sa_json = os.environ.get("FIREBASE_SA", "").strip()
    db_url = _resolved_db_url()
    rtdb_vc = _read_rtdb_latest_version_code(db_url, sa_json)

    min_monotonic_base = 100
    run_num = int(os.environ.get("GITHUB_RUN_NUMBER", "1"))
    input_vc = os.environ.get("INPUT_VERSION_CODE", "").strip()
    if input_vc.isdigit():
        version_code = int(input_vc)
        if version_code <= rtdb_vc:
            raise SystemExit(
                f"::error::Explicit versionCode ({version_code}) must be greater than "
                f"existing RTDB latestVersionCode ({rtdb_vc})."
            )
    else:
        version_code = max(gradle_vc + 1, rtdb_vc + 1, min_monotonic_base + run_num)

    input_min = os.environ.get("INPUT_MIN_VC", "").strip()
    min_vc = int(input_min) if input_min.isdigit() else 1

    notes = os.environ.get("INPUT_NOTES", "").strip()
    if not notes:
        try:
            notes = subprocess.check_output(
                ["git", "log", "-1", "--pretty=%s"], text=True
            ).strip()
        except Exception:
            notes = "Bug fixes and improvements"
    notes = _single_line(notes or "Bug fixes and improvements")

    env_values = {
        "PAYHOOK_VERSION_NAME": version_name,
        "PAYHOOK_VERSION_CODE": version_code,
        "MIN_SUPPORTED_VERSION_CODE": min_vc,
        "RELEASE_NOTES": notes,
    }
    output_values = {
        "version_name": version_name,
        "version_code": version_code,
        "min_supported_version_code": min_vc,
        "release_notes": notes,
    }
    _append_github_file("GITHUB_ENV", env_values)
    _append_github_file("GITHUB_OUTPUT", output_values)
    print(f"Resolved v{version_name} (versionCode={version_code}, minSupported={min_vc})")


def cmd_verify_badging() -> None:
    line = os.environ["APK_BADGING"]
    print(line)
    vc = re.search(r"versionCode='(\d+)'", line)
    vn = re.search(r"versionName='([^']+)'", line)
    exp_vc = os.environ["PAYHOOK_VERSION_CODE"]
    exp_vn = os.environ["PAYHOOK_VERSION_NAME"]
    if not vc or vc.group(1) != exp_vc:
        raise SystemExit(
            f"::error::Built APK versionCode ({vc.group(1) if vc else None}) != expected ({exp_vc})"
        )
    if not vn or vn.group(1) != exp_vn:
        raise SystemExit(
            f"::error::Built APK versionName ({vn.group(1) if vn else None}) != expected ({exp_vn})"
        )


def _resolve_apk_filename(raw_filename: str, version_name: str, dist_dir: Path) -> str:
    """Resolves and validates the release APK filename against dist/ when available."""
    apk_filename = raw_filename.strip()
    if not apk_filename:
        if dist_dir.is_dir():
            dist_apks = sorted(
                p
                for p in dist_dir.glob("*.apk")
                if p.is_file() and not p.name.endswith("-unsigned.apk")
            )
            if len(dist_apks) != 1:
                raise SystemExit(
                    f"::error::Expected 1 release APK in '{dist_dir}', found {[p.name for p in dist_apks]}"
                )
            apk_filename = dist_apks[0].name
        elif version_name:
            apk_filename = f"payhook-v{version_name}.apk"

    if (
        not apk_filename
        or not apk_filename.endswith(".apk")
        or "/" in apk_filename
        or "\\" in apk_filename
        or apk_filename == "payhook-v.apk"
    ):
        raise SystemExit(f"::error::Invalid APK filename for RTDB update: {apk_filename!r}")

    if dist_dir.is_dir() and not (dist_dir / apk_filename).is_file():
        raise SystemExit(f"::error::APK '{apk_filename}' not found in '{dist_dir}'")
    return apk_filename


def _resolve_apk_sha256(raw_sha256: str, apk_filename: str, dist_dir: Path) -> str:
    """Resolves and validates the 64-char hex APK SHA-256 checksum."""
    sha256 = raw_sha256.strip()
    if not sha256:
        sha_file = dist_dir / f"{apk_filename}.sha256"
        if sha_file.is_file():
            tokens = sha_file.read_text(encoding="utf-8").strip().split()
            if tokens:
                sha256 = tokens[0]
    if not re.fullmatch(r"[0-9a-fA-F]{64}", sha256):
        raise SystemExit(f"::error::Invalid APK SHA-256 for RTDB update: {sha256!r}")
    return sha256.lower()


def build_update_payload(
    env: Mapping[str, str] | None = None,
    published_at_ms: int | None = None,
) -> dict[str, object]:
    """Builds and validates the Firebase RTDB app_config/update JSON payload."""
    env_map = os.environ if env is None else env
    repo = env_map.get("GITHUB_REPOSITORY", "").strip()
    version_name = env_map.get("PAYHOOK_VERSION_NAME", "").strip()
    if not repo or not version_name:
        raise SystemExit("::error::GITHUB_REPOSITORY and PAYHOOK_VERSION_NAME are required.")

    dist_dir = Path(env_map.get("APK_DIST_DIR", "").strip() or "dist")
    apk_filename = _resolve_apk_filename(env_map.get("APK_FILENAME", ""), version_name, dist_dir)
    sha256 = _resolve_apk_sha256(env_map.get("APK_SHA256", ""), apk_filename, dist_dir)
    apk_url = f"https://github.com/{repo}/releases/download/v{version_name}/{apk_filename}"
    if not apk_url.endswith(f"/{apk_filename}"):
        raise SystemExit(f"::error::Generated apkUrl ({apk_url}) is missing APK filename ({apk_filename})")

    return {
        "latestVersionCode": int(env_map["PAYHOOK_VERSION_CODE"]),
        "latestVersionName": version_name,
        "minSupportedVersionCode": int(env_map["MIN_SUPPORTED_VERSION_CODE"]),
        "apkUrl": apk_url,
        "sha256": sha256,
        "releaseNotes": env_map.get("RELEASE_NOTES", ""),
        "publishedAt": published_at_ms if published_at_ms is not None else int(time.time() * 1000),
    }


def cmd_push_update() -> None:
    sa_json = os.environ.get("FIREBASE_SA", "").strip()
    if not sa_json:
        print("::warning::FIREBASE_SERVICE_ACCOUNT_JSON secret not set; skipping automatic RTDB update push.")
        return

    payload = build_update_payload()
    access_token = get_firebase_token(sa_json)

    db_url = _resolved_db_url()
    put_req = urllib.request.Request(
        f"{db_url}/app_config/update.json",
        data=json.dumps(payload).encode("utf-8"),
        method="PUT",
        headers={
            "Authorization": f"Bearer {access_token}",
            "Content-Type": "application/json",
        },
    )
    with urllib.request.urlopen(put_req, timeout=15) as resp:
        print(f"Updated Firebase RTDB app_config/update ({resp.status}): apkUrl={payload['apkUrl']}")


def main(argv: list[str]) -> int:
    if len(argv) != 2:
        print("Usage: firebase_rtdb.py <resolve-meta|verify-badging|push-update>", file=sys.stderr)
        return 2
    cmd = argv[1]
    if cmd == "resolve-meta":
        cmd_resolve_meta()
    elif cmd == "verify-badging":
        cmd_verify_badging()
    elif cmd == "push-update":
        cmd_push_update()
    else:
        print(f"Unknown command: {cmd}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
