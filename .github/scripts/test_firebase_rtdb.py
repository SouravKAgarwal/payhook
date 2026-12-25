#!/usr/bin/env python3
"""Unit tests for .github/scripts/firebase_rtdb.py."""

from __future__ import annotations

import json
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import firebase_rtdb


VALID_SHA256 = "7a35adf10836a1fef1f0df298f6379d86ed837c3ff6acbe15d5688914a29e059"


class _FakeHttpResponse:
    status = 200

    def __enter__(self) -> _FakeHttpResponse:
        return self

    def __exit__(self, *args: object) -> None:
        return None


class FirebaseRtdbTests(unittest.TestCase):
    def _base_env(self, dist_dir: Path | None = None) -> dict[str, str]:
        env = {
            "FIREBASE_SA": '{"client_email":"ci@example.com","private_key":"unused"}',
            "FIREBASE_DB_URL": "https://example-default-rtdb.firebaseio.com",
            "GITHUB_REPOSITORY": "SouravKAgarwal/payhook",
            "PAYHOOK_VERSION_NAME": "2.3.004",
            "PAYHOOK_VERSION_CODE": "118",
            "MIN_SUPPORTED_VERSION_CODE": "1",
            "RELEASE_NOTES": "Bug fixes",
            "APK_FILENAME": "",
            "APK_SHA256": VALID_SHA256,
        }
        if dist_dir is not None:
            env["APK_DIST_DIR"] = str(dist_dir)
        return env

    def test_build_update_payload_uses_explicit_apk_filename_and_ignores_unsigned_in_dist(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            dist_dir = Path(tmp) / "dist"
            dist_dir.mkdir()
            (dist_dir / "app-release-unsigned.apk").write_bytes(b"unsigned")
            (dist_dir / "payhook-v2.3.004.apk").write_bytes(b"signed")

            env = self._base_env(dist_dir)
            env["APK_FILENAME"] = "payhook-v2.3.004.apk"
            payload = firebase_rtdb.build_update_payload(env, published_at_ms=123456)
            self.assertEqual(
                payload["apkUrl"],
                "https://github.com/SouravKAgarwal/payhook/releases/download/v2.3.004/payhook-v2.3.004.apk",
            )

            env["APK_FILENAME"] = ""
            payload_from_dist = firebase_rtdb.build_update_payload(env, published_at_ms=123456)
            self.assertEqual(
                payload_from_dist["apkUrl"],
                "https://github.com/SouravKAgarwal/payhook/releases/download/v2.3.004/payhook-v2.3.004.apk",
            )

    def test_push_update_recovers_apk_filename_from_dist_when_env_empty(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            dist_dir = Path(tmp) / "dist"
            dist_dir.mkdir()
            (dist_dir / "payhook-v2.3.004.apk").write_bytes(b"apk")

            captured_payload: dict[str, object] = {}

            def fake_urlopen(req, timeout=15):  # noqa: ANN001, ARG001
                captured_payload.update(json.loads(req.data.decode("utf-8")))
                return _FakeHttpResponse()

            env = self._base_env(dist_dir)
            with (
                mock.patch.dict(os.environ, env, clear=True),
                mock.patch.object(firebase_rtdb, "get_firebase_token", return_value="tok"),
                mock.patch.object(firebase_rtdb.urllib.request, "urlopen", side_effect=fake_urlopen),
            ):
                firebase_rtdb.cmd_push_update()

            self.assertEqual(
                captured_payload["apkUrl"],
                "https://github.com/SouravKAgarwal/payhook/releases/download/v2.3.004/payhook-v2.3.004.apk",
            )

    def test_build_update_payload_falls_back_to_versioned_filename_without_dist(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            missing_dist = Path(tmp) / "missing_dist"
            env = self._base_env(missing_dist)
            payload = firebase_rtdb.build_update_payload(env, published_at_ms=123456)
            self.assertEqual(
                payload["apkUrl"],
                "https://github.com/SouravKAgarwal/payhook/releases/download/v2.3.004/payhook-v2.3.004.apk",
            )
            self.assertEqual(payload["publishedAt"], 123456)

    def test_build_update_payload_recovers_sha256_from_dist_checksum_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            dist_dir = Path(tmp) / "dist"
            dist_dir.mkdir()
            (dist_dir / "payhook-v2.3.004.apk").write_bytes(b"apk")
            (dist_dir / "payhook-v2.3.004.apk.sha256").write_text(
                f"{VALID_SHA256}  payhook-v2.3.004.apk\n",
                encoding="utf-8",
            )
            env = self._base_env(dist_dir)
            env["APK_SHA256"] = ""
            payload = firebase_rtdb.build_update_payload(env, published_at_ms=123456)
            self.assertEqual(payload["sha256"], VALID_SHA256)

    def test_build_update_payload_rejects_missing_or_mismatched_apk_in_dist(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            dist_dir = Path(tmp) / "dist"
            dist_dir.mkdir()
            (dist_dir / "payhook-v2.3.004.apk").write_bytes(b"apk")

            env = self._base_env(dist_dir)
            env["APK_FILENAME"] = "wrong.apk"
            with self.assertRaises(SystemExit):
                firebase_rtdb.build_update_payload(env)

            env["APK_FILENAME"] = "../payhook-v2.3.004.apk"
            with self.assertRaises(SystemExit):
                firebase_rtdb.build_update_payload(env)

            env["APK_FILENAME"] = "payhook-v2.3.004.apk"
            env["PAYHOOK_VERSION_NAME"] = ""
            with self.assertRaises(SystemExit):
                firebase_rtdb.build_update_payload(env)


if __name__ == "__main__":
    unittest.main()
