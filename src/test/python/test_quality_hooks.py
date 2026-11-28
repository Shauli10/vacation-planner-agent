import importlib.util
import io
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest import mock


HOOK = Path(__file__).resolve().parents[3] / ".githooks" / "quality.py"
spec = importlib.util.spec_from_file_location("quality_hook", HOOK)
quality = importlib.util.module_from_spec(spec)
spec.loader.exec_module(quality)


class QualityHookTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.original_root = quality.ROOT
        quality.ROOT = self.root
        self.git("init", "-q")
        self.git("config", "user.name", "Test")
        self.git("config", "user.email", "test@example.invalid")
        self.write("pom.xml", "<project/>")
        self.write("src/A.java", "unformatted")
        self.write("src/B.java", "unchanged")
        self.git("add", ".")
        self.git("-c", "core.hooksPath=", "commit", "-qm", "baseline")
        self.base = self.git("rev-parse", "HEAD").strip()

    def tearDown(self):
        quality.ROOT = self.original_root
        self.temp.cleanup()

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.root, text=True)

    def write(self, name, text):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    @staticmethod
    def fixes(directory):
        (directory / "src/A.java").write_text("formatted", encoding="utf-8")
        (directory / "src/B.java").write_text("unrelated fix", encoding="utf-8")

    def test_only_staged_files_are_fixed_and_staged(self):
        self.write("src/A.java", "new staged")
        self.git("add", "src/A.java")
        self.write("src/B.java", "unstaged work")
        with mock.patch.object(quality, "tools", self.fixes):
            quality.pre_commit()
        self.assertEqual(self.git("show", ":src/A.java"), "formatted")
        self.assertEqual((self.root / "src/B.java").read_text(), "unstaged work")
        self.assertEqual(self.git("show", ":src/B.java"), "unchanged")

    def test_partial_staging_is_never_overwritten(self):
        self.write("src/A.java", "staged")
        self.git("add", "src/A.java")
        self.write("src/A.java", "unstaged")
        with mock.patch.object(quality, "tools", self.fixes):
            with self.assertRaisesRegex(RuntimeError, "unstaged changes"):
                quality.pre_commit()
        self.assertEqual((self.root / "src/A.java").read_text(), "unstaged")
        self.assertEqual(self.git("show", ":src/A.java"), "staged")

    def test_push_checks_commit_not_worktree(self):
        self.write("src/A.java", "bad committed")
        self.git("add", "src/A.java")
        self.git("-c", "core.hooksPath=", "commit", "-qm", "bad")
        tip = self.git("rev-parse", "HEAD").strip()
        self.write("src/A.java", "uncommitted work")
        refs = f"refs/heads/main {tip} refs/heads/main {self.base}\n"
        with mock.patch.object(quality, "tools", self.fixes), mock.patch.object(sys, "stdin", io.StringIO(refs)):
            with self.assertRaisesRegex(RuntimeError, "quality fixes pending"):
                quality.pre_push()
        self.assertEqual((self.root / "src/A.java").read_text(), "uncommitted work")

    def test_push_ignores_baseline_files_and_allows_deletion(self):
        self.write("src/A.java", "formatted")
        self.git("add", "src/A.java")
        self.git("-c", "core.hooksPath=", "commit", "-qm", "fixed")
        tip = self.git("rev-parse", "HEAD").strip()
        refs = f"refs/heads/main {tip} refs/heads/main {self.base}\nrefs/heads/old {'0' * 40} refs/heads/old {self.base}\n"
        with mock.patch.object(quality, "tools", self.fixes), mock.patch.object(sys, "stdin", io.StringIO(refs)):
            quality.pre_push()

    def test_git_invokes_pre_commit_hook(self):
        hooks = self.root / ".githooks"
        hooks.mkdir()
        shutil.copy2(HOOK, hooks / "quality.py")
        shutil.copy2(HOOK.parent / "pre-commit", hooks / "pre-commit")
        (hooks / "pre-commit").chmod(0o755)
        self.git("config", "core.hooksPath", ".githooks")
        self.write("notes.txt", "no java changes")
        self.git("add", "notes.txt")
        self.git("commit", "-qm", "hook check")
        self.assertEqual(self.git("show", "HEAD:notes.txt"), "no java changes")


if __name__ == "__main__":
    unittest.main()
