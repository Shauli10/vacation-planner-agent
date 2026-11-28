#!/usr/bin/env python
"""Run Java quality tools against an isolated Git index or commit."""

import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile


ROOT = Path(subprocess.check_output(["git", "rev-parse", "--show-toplevel"], text=True).strip())


def git(*args, env=None, check=True):
    return subprocess.run(
        ["git", *args], cwd=ROOT, env=env, stdout=subprocess.PIPE,
        stderr=subprocess.PIPE, check=check,
    )


def java_paths(data):
    return [os.fsdecode(path) for path in data.split(b"\0") if path.endswith(b".java")]


def materialize(directory, env):
    prefix = str(directory) + os.sep
    subprocess.run(["git", "checkout-index", "--all", "--prefix=" + prefix],
                   cwd=ROOT, env=env, check=True)


def tools(directory):
    executable = shutil.which("mvn")
    if not executable:
        raise RuntimeError("Maven (mvn) is required for Java quality hooks")
    command = [executable, "-B", "-ntp", "-DskipTests", "rewrite:run", "spotless:apply"]
    if os.name == "nt" and executable.lower().endswith((".cmd", ".bat")):
        command = [os.environ.get("COMSPEC", "cmd.exe"), "/c", *command]
    subprocess.run(command, cwd=directory, check=True)


def snapshot_files(directory, paths):
    return {path: (directory / path).read_bytes() for path in paths if (directory / path).is_file()}


def pre_commit():
    paths = java_paths(git("diff", "--cached", "--name-only", "--diff-filter=ACMR", "-z").stdout)
    if not paths:
        return
    for path in paths:
        if git("diff", "--quiet", "--", path, check=False).returncode != 0:
            raise RuntimeError(f"Staged Java file has unstaged changes: {path}. Stage or separate them before committing.")
    before_index = {path: git("rev-parse", ":" + path).stdout for path in paths}
    with tempfile.TemporaryDirectory(prefix="vacation-quality-") as temp:
        directory = Path(temp)
        materialize(directory, os.environ.copy())
        before = snapshot_files(directory, paths)
        tools(directory)
        after = snapshot_files(directory, paths)
        if before.keys() != after.keys():
            raise RuntimeError("A quality tool removed a staged Java file; no fixes were applied.")
        changed = [path for path in paths if before[path] != after[path]]
        for path in changed:
            if (git("rev-parse", ":" + path).stdout != before_index[path]
                    or git("diff", "--quiet", "--", path, check=False).returncode != 0):
                raise RuntimeError(f"Index or worktree changed during quality checks: {path}; no fixes were applied.")
        for path in changed:
            (ROOT / path).write_bytes(after[path])
        if changed:
            subprocess.run(["git", "add", "--", *changed], cwd=ROOT, check=True)
            print("Applied and staged Java fixes:", *changed, sep="\n  ", flush=True)


def commit_paths(local_sha, remote_sha):
    local_commit = git("rev-parse", "--verify", local_sha + "^{commit}", check=False)
    if local_commit.returncode:
        raise RuntimeError(f"Cannot inspect pushed object {local_sha} as a commit.")
    commit = local_commit.stdout.decode().strip()
    if set(remote_sha) == {"0"}:
        return commit, java_paths(git("ls-tree", "-r", "--name-only", "-z", commit).stdout)
    remote_commit = git("rev-parse", "--verify", remote_sha + "^{commit}", check=False)
    if remote_commit.returncode:
        print("Remote tip is not available locally; checking all Java files in the pushed commit.", file=sys.stderr)
        return commit, java_paths(git("ls-tree", "-r", "--name-only", "-z", commit).stdout)
    return commit, java_paths(git("diff", "--name-only", "--diff-filter=ACMR", "-z",
                                   remote_commit.stdout.decode().strip(), commit).stdout)


def pre_push():
    updates = [line.split() for line in sys.stdin if line.strip()]
    for update in updates:
        if len(update) != 4:
            raise RuntimeError("Invalid pre-push ref update.")
        _, local_sha, _, remote_sha = update
        if set(local_sha) == {"0"}:
            continue
        commit, paths = commit_paths(local_sha, remote_sha)
        if not paths:
            continue
        with tempfile.TemporaryDirectory(prefix="vacation-quality-") as temp:
            directory = Path(temp)
            env = os.environ.copy()
            env["GIT_INDEX_FILE"] = str(directory / "index")
            subprocess.run(["git", "read-tree", commit], cwd=ROOT, env=env, check=True)
            snapshot = directory / "tree"
            snapshot.mkdir()
            materialize(snapshot, env)
            before = snapshot_files(snapshot, paths)
            tools(snapshot)
            after = snapshot_files(snapshot, paths)
            changed = [path for path in paths if before.get(path) != after.get(path)]
            if changed:
                raise RuntimeError("Pushed commit has Java quality fixes pending:\n  "
                                   + "\n  ".join(changed)
                                   + "\nRun mvn rewrite:run spotless:apply, review and commit the fixes before pushing.")


if __name__ == "__main__":
    try:
        os.chdir(ROOT)
        if len(sys.argv) != 2 or sys.argv[1] not in ("pre-commit", "pre-push"):
            raise RuntimeError("Usage: quality.py pre-commit|pre-push")
        (pre_commit if sys.argv[1] == "pre-commit" else pre_push)()
    except (RuntimeError, OSError, subprocess.CalledProcessError) as error:
        print(f"Java quality hook failed: {error}", file=sys.stderr)
        sys.exit(1)
