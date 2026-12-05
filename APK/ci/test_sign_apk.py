"""Signing boundary checks without requiring an Android SDK or real secrets."""
import base64
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).with_name("sign-apk.sh")


class SigningTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.tools = self.root / "sdk/build-tools/37.0.0"
        self.tools.mkdir(parents=True)
        self.log = self.root / "commands.jsonl"
        for tool in ("apksigner", "zipalign"):
            executable = self.tools / tool
            executable.write_text(
                "#!/usr/bin/env python3\n"
                "import json, os, pathlib, shutil, sys\n"
                "with open(os.environ['COMMAND_LOG'], 'a') as f:\n"
                " f.write(json.dumps([pathlib.Path(sys.argv[0]).name, *sys.argv[1:]]) + '\\n')\n"
                "if sys.argv[1] == 'verify':\n"
                " sys.exit(int(os.environ.get('VERIFY_EXIT', '0')))\n"
                "if sys.argv[1] == 'sign' and os.environ.get('SIGN_EXIT'):\n"
                " sys.exit(int(os.environ['SIGN_EXIT']))\n"
                "if pathlib.Path(sys.argv[0]).name == 'zipalign':\n"
                " shutil.copyfile(sys.argv[-2], sys.argv[-1])\n"
                "else:\n"
                " shutil.copyfile(sys.argv[-1], sys.argv[sys.argv.index('--out') + 1])\n"
            )
            executable.chmod(0o755)
        self.keystore = self.root / "release key.jks"
        self.keystore.write_text("test fixture")
        self.apk = self.root / "unsigned.apk"
        self.apk.write_bytes(b"unsigned fixture")
        self.output = self.root / "signed.apk"
        self.env = {
            **os.environ,
            "ANDROID_HOME": str(self.root / "sdk"),
            "ANDROID_BUILD_TOOLS_VERSION": "37.0.0",
            "ANDROID_KEYSTORE_BASE64": base64.b64encode(self.keystore.read_bytes()).decode(),
            "ANDROID_KEYSTORE_PASSWORD": "store-secret-value",
            "ANDROID_KEY_ALIAS": "release",
            "ANDROID_KEY_PASSWORD": "key-secret-value",
            "COMMAND_LOG": str(self.log),
            "TMPDIR": str(self.root),
        }

    def run_script(self, *args):
        return subprocess.run(
            ["sh", str(SCRIPT), *map(str, args)], env=self.env,
            text=True, capture_output=True,
        )

    def test_checks_configuration_without_sdk_or_signing(self):
        del self.env["ANDROID_HOME"]
        result = self.run_script("--check")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(self.log.exists())

    def test_missing_secret_fails_before_signing(self):
        for name in ("ANDROID_KEYSTORE_BASE64", "ANDROID_KEYSTORE_PASSWORD",
                     "ANDROID_KEY_ALIAS", "ANDROID_KEY_PASSWORD"):
            with self.subTest(name=name):
                value = self.env.pop(name)
                result = self.run_script("--check")
                self.env[name] = value
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(name, result.stderr)
        self.assertFalse(self.log.exists())

    def test_invalid_base64_fails(self):
        self.env["ANDROID_KEYSTORE_BASE64"] = "not base64!"
        result = self.run_script("--check")
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(self.log.exists())
        self.assertEqual(list(self.root.glob(".apk-signing.*")), [])

    def test_aligns_before_signing_and_verifies_result(self):
        result = self.run_script(self.apk, self.output)
        self.assertEqual(result.returncode, 0, result.stderr)
        commands = [json.loads(line) for line in self.log.read_text().splitlines()]
        self.assertEqual([cmd[0] for cmd in commands], ["zipalign", "apksigner", "apksigner"])
        self.assertEqual(commands[0][1:5], ["-P", "16", "-f", "4"])
        self.assertEqual(commands[1][1], "sign")
        self.assertTrue(commands[1][commands[1].index("--ks") + 1].endswith("/keystore.jks"))
        self.assertIn("env:ANDROID_KEYSTORE_PASSWORD", commands[1])
        self.assertIn("env:ANDROID_KEY_PASSWORD", commands[1])
        self.assertEqual(commands[2], ["apksigner", "verify", "--verbose", "--print-certs", str(self.output)])
        self.assertTrue(self.output.exists())
        self.assertEqual(self.apk.read_bytes(), b"unsigned fixture")
        for secret in ("store-secret-value", "key-secret-value"):
            self.assertNotIn(secret, self.log.read_text() + result.stdout + result.stderr)
        self.assertEqual(list(self.root.glob(".apk-signing.*")), [])

    def test_verification_failure_aborts_and_cleans_temporary_files(self):
        self.env["VERIFY_EXIT"] = "1"
        result = self.run_script(self.apk, self.output)
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(list(self.root.glob(".apk-signing.*")), [])

    def test_signing_failure_aborts_before_verification(self):
        self.env["SIGN_EXIT"] = "1"
        result = self.run_script(self.apk, self.output)
        self.assertNotEqual(result.returncode, 0)
        commands = [json.loads(line) for line in self.log.read_text().splitlines()]
        self.assertEqual(len(commands), 2)
        self.assertFalse(self.output.exists())
        self.assertEqual(list(self.root.glob(".apk-signing.*")), [])



class VersionTest(unittest.TestCase):
    def version(self, tag):
        script = Path(__file__).with_name("version.sh")
        result = subprocess.run(["sh", str(script), tag], text=True, capture_output=True)
        return result, dict(line.split("=", 1) for line in result.stdout.splitlines())

    def test_stable_tag(self):
        result, values = self.version("v1.0.0")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(values["VERSION"], "1.0.0")
        self.assertEqual(values["VERSION_CODE"], "1000099")
        self.assertEqual(values["PRERELEASE"], "false")

    def test_prerelease_codes_increase_up_to_stable(self):
        codes = [int(self.version(t)[1]["VERSION_CODE"]) for t in (
            "v1.2.3-alpha.1", "v1.2.3-alpha.2",
            "v1.2.3-beta.1", "v1.2.3")]
        self.assertEqual(codes, sorted(codes))
        self.assertEqual(len(set(codes)), 4)

    def test_invalid_tag_fails(self):
        self.assertNotEqual(self.version("v1.0")[0].returncode, 0)
        self.assertNotEqual(self.version("android-v1.0.0")[0].returncode, 0)


if __name__ == "__main__":
    unittest.main()
