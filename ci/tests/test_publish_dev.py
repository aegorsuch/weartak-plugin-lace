import importlib.util
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch


SPEC = importlib.util.spec_from_file_location(
    "publish_dev", Path(__file__).resolve().parents[1] / "publish_dev.py"
)
publish_dev = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(publish_dev)


class DevPublicationTest(unittest.TestCase):
    def test_command_output_normalizes_windows_line_endings(self):
        result = subprocess.CompletedProcess(args=["command"], returncode=0, stdout=b"one\r\ntwo\r\n")
        with patch.object(publish_dev.subprocess, "run", return_value=result):
            self.assertEqual("one\ntwo", publish_dev.run("command"))

    def test_version_must_exceed_all_previously_published_versions(self):
        publish_dev.verify_version(publish_dev.PACKAGE, 592, [590, 591])
        for code in (590, 591):
            with self.subTest(code=code), self.assertRaises(publish_dev.PublishError):
                publish_dev.verify_version(publish_dev.PACKAGE, code, [590, 591])
        with self.assertRaises(publish_dev.PublishError):
            publish_dev.verify_version("com.weartak.plugin.lace", 592, [590])

    def test_signer_requires_exactly_one_dedicated_signer(self):
        valid = f"Signer #1 certificate SHA-256 digest: {publish_dev.SIGNER}"
        with patch.object(publish_dev, "run", return_value=valid):
            publish_dev.verify_signer("apksigner", Path("test.apk"))
        for output in ("", valid + "\nSigner #2 certificate SHA-256 digest: " + publish_dev.SIGNER):
            with self.subTest(output=output), patch.object(publish_dev, "run", return_value=output):
                with self.assertRaises(publish_dev.PublishError):
                    publish_dev.verify_signer("apksigner", Path("test.apk"))

    def test_missing_dev_release_apk_fails_closed(self):
        releases = '[[{"tag_name":"dev-test","assets":[]}]]'
        with patch.object(publish_dev, "run", return_value=releases):
            with self.assertRaises(publish_dev.PublishError):
                publish_dev.published_dev_codes("aapt")

    def test_apk_identity_requires_parseable_version(self):
        valid = "package: name='com.weartak.plugin.lace.dev' versionCode='591' versionName='5.9.0-dev'"
        with patch.object(publish_dev, "run", return_value=valid):
            self.assertEqual((publish_dev.PACKAGE, 591, "5.9.0-dev"), publish_dev.apk_info("aapt", Path("test.apk")))
        with patch.object(publish_dev, "run", return_value="package: broken"):
            with self.assertRaises(publish_dev.PublishError):
                publish_dev.apk_info("aapt", Path("test.apk"))

    def test_existing_version_is_rejected_before_remote_write(self):
        sha = "a" * 40
        responses = ["", sha, json.dumps({"sha": sha})]
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "test.apk"
            apk.write_bytes(b"apk")
            with patch.object(publish_dev, "run", side_effect=responses) as run, \
                    patch.object(publish_dev, "apk_info", return_value=(publish_dev.PACKAGE, 591, "5.9.0-dev")), \
                    patch.object(publish_dev, "verify_signer"), \
                    patch.object(publish_dev, "published_dev_codes", return_value=[591]):
                with self.assertRaises(publish_dev.PublishError):
                    publish_dev.publish(apk, "aapt", "apksigner")
                self.assertEqual(3, run.call_count)

    def test_tag_is_created_at_verified_commit_before_release(self):
        sha = "a" * 40
        responses = ["", sha, json.dumps({"sha": sha}), json.dumps({"object": {"sha": sha}}), ""]
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "test.apk"
            apk.write_bytes(b"apk")
            with patch.object(publish_dev, "run", side_effect=responses) as run, \
                    patch.object(publish_dev, "apk_info", return_value=(publish_dev.PACKAGE, 591, "5.9.0-dev")), \
                    patch.object(publish_dev, "verify_signer"), \
                    patch.object(publish_dev, "published_dev_codes", return_value=[590]):
                tag, actual_sha, code, _ = publish_dev.publish(apk, "aapt", "apksigner")
                self.assertEqual((sha, 591), (actual_sha, code))
                self.assertIn(f"ref=refs/tags/{tag}", run.call_args_list[3].args)
                self.assertIn(f"sha={sha}", run.call_args_list[3].args)
                self.assertIn("--verify-tag", run.call_args_list[4].args)


if __name__ == "__main__":
    unittest.main()
