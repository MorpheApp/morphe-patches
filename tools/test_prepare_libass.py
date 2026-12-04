# Copyright 2026 Morphe.
# https://github.com/MorpheApp/morphe-patches
#
# See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.

"""Negative checks for release staging."""
import importlib.util
import io
import json
from pathlib import Path
import tarfile
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("prepare_libass", Path(__file__).with_name("prepare-libass.py"))
release = importlib.util.module_from_spec(spec)
spec.loader.exec_module(release)


class ReleaseTest(unittest.TestCase):
    def test_corrupt_download_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "SHA256SUMS").write_bytes(b"corrupt")
            with self.assertRaisesRegex(ValueError, "checksum mismatch"):
                release.stage(root, root / "out")
            self.assertFalse((root / "out").exists())

    def test_link_cannot_be_read_as_payload(self):
        data = io.BytesIO()
        with tarfile.open(fileobj=data, mode="w") as archive:
            member = tarfile.TarInfo("payload")
            member.type = tarfile.SYMTYPE
            member.linkname = "/etc/passwd"
            archive.addfile(member)
        data.seek(0)
        with tarfile.open(fileobj=data) as archive:
            with self.assertRaises(ValueError):
                release.read(archive, "payload")

    def test_mismatched_source_release_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            hashes = {}
            for kind, version in (("native", "0.1.0"), ("source", "other")):
                name = f"libass-jni-0.1.0-{kind}.tar.gz"
                data = json.dumps({"version": version}).encode()
                with tarfile.open(root / name, "w:gz") as archive:
                    member = tarfile.TarInfo("release.json")
                    member.size = len(data)
                    archive.addfile(member, io.BytesIO(data))
                hashes[name] = release.digest((root / name).read_bytes())
            (root / "SHA256SUMS").write_text("".join(f"{sha}  {name}\n" for name, sha in hashes.items()))
            hashes["SHA256SUMS"] = release.digest((root / "SHA256SUMS").read_bytes())
            with patch.object(release, "HASHES", hashes):
                with self.assertRaisesRegex(ValueError, "Native/source release mismatch"):
                    release.stage(root, root / "out")
            self.assertFalse((root / "out").exists())


if __name__ == "__main__":
    unittest.main()
