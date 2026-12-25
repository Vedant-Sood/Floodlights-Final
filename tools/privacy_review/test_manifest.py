"""Deterministic static tests; no application or native runtime imports."""

import unittest

from check_manifest import inspect


class ManifestReview(unittest.TestCase):
    def test_candidate_and_network(self):
        base = b'<manifest xmlns:android="http://schemas.android.com/apk/res/android">%s</manifest>'
        ok, message = inspect(base % b'<uses-permission android:name="android.permission.CAMERA"/>')
        self.assertTrue(ok)
        self.assertIn("NOT cleared", message)
        for tag in (b"uses-permission", b"uses-permission-sdk-23", b"uses-permission-sdk-m"):
            for permission in (
                b"android.permission.INTERNET",
                b"android.permission.ACCESS_NETWORK_STATE",
            ):
                self.assertFalse(
                    inspect(base % (b"<" + tag + b' android:name="' + permission + b'"/>'))[0]
                )
        self.assertFalse(inspect(base % b'<uses-permission android:name="${unresolved}"/>')[0])
        self.assertFalse(inspect(base % b"<uses-permission/>")[0])
        self.assertFalse(
            inspect(base % b'<uses-permission-sdk-99 android:name="android.permission.INTERNET"/>')[
                0
            ]
        )

    def test_invalid_and_entities(self):
        for data in (
            b"",
            b"<other/>",
            b"<manifest>",
            b"<!DOCTYPE manifest><manifest/>",
            "<!DOCTYPE manifest><manifest/>".encode("utf-16"),
            b"x" * 2_000_001,
        ):
            self.assertFalse(inspect(data)[0])


if __name__ == "__main__":
    unittest.main()
