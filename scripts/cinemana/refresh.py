"""Refresh the embedded Cinemana provider from the user's C2/main branch."""

import argparse
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile


ROOT = Path(__file__).resolve().parents[2]
VENDOR = ROOT / "vendor/c2-cinemana"
ASSETS = ROOT / "composeApp/src/androidMain/assets/cinemana"
LOCK = VENDOR / "UPSTREAM_COMMIT"
UPSTREAM = "https://github.com/alwansan/C2.git"
TREES = ("src", "public", "test", "package.json")


def git(directory, *args):
    return subprocess.check_output(["git", "-C", str(directory), *args])


def extract_sources(source, revision, destination, archive):
    destination.mkdir()
    archive.write_bytes(git(source, "archive", revision, "--", *TREES))
    with tarfile.open(archive) as tar:
        for entry in tar.getmembers():
            if not (entry.isdir() or entry.isfile()) or Path(entry.name).parts[0] not in TREES:
                raise SystemExit(f"Unsupported C2 source entry: {entry.name}")
        tar.extractall(destination, filter="data")


def preserve_cn_changes(previous, vendor, snapshot):
    for root in TREES:
        paths = set()
        for directory in (previous, vendor, snapshot):
            subtree = directory / root
            files = (subtree,) if subtree.is_file() else subtree.rglob("*")
            paths.update(path.relative_to(directory) for path in files if path.is_file())
        for path in sorted(paths):
            base, current, upcoming = (directory / path for directory in (previous, vendor, snapshot))
            base_bytes, current_bytes, upcoming_bytes = (
                file.read_bytes() if file.is_file() else None for file in (base, current, upcoming)
            )
            if current_bytes in (base_bytes, upcoming_bytes):
                continue
            if upcoming_bytes != base_bytes:
                if None in (base_bytes, current_bytes, upcoming_bytes):
                    raise SystemExit(f"Resolve conflicting C2 and CN changes in {path}")
                result = subprocess.run(
                    ["git", "merge-file", "-p", str(current), str(base), str(upcoming)],
                    capture_output=True,
                )
                if result.returncode != 0:
                    raise SystemExit(f"Resolve conflicting C2 and CN changes in {path}")
                current_bytes = result.stdout
            if current_bytes is None:
                upcoming.unlink()
            else:
                upcoming.parent.mkdir(parents=True, exist_ok=True)
                upcoming.write_bytes(current_bytes)


def refresh(source=None):
    with tempfile.TemporaryDirectory(prefix="cn-c2-") as temp:
        workspace = Path(temp)
        if source is None:
            source = workspace / "upstream"
            source.mkdir()
            git(source, "init", "--quiet")
            git(source, "fetch", "--no-tags", "--depth=1", UPSTREAM, "refs/heads/main")
            revision = git(source, "rev-parse", "FETCH_HEAD").decode().strip()
        else:
            revision = git(source, "rev-parse", "refs/heads/main").decode().strip()

        previous = LOCK.read_text().strip()
        if previous == revision:
            print(f"C2/main is already at {revision}")
            return

        dirty = git(ROOT, "status", "--porcelain", "--", str(VENDOR.relative_to(ROOT)), str(ASSETS.relative_to(ROOT)))
        if dirty:
            raise SystemExit("Commit or stash local provider edits before refreshing it.")

        try:
            git(source, "cat-file", "-e", f"{previous}^{{commit}}")
            previous_source = source
        except subprocess.CalledProcessError:
            previous_source = workspace / "previous-source"
            previous_source.mkdir()
            git(previous_source, "init", "--quiet")
            git(previous_source, "fetch", "--depth=1", UPSTREAM, previous)
        archive = workspace / "sources.tar"
        old_snapshot = workspace / "previous"
        snapshot = workspace / "snapshot"
        extract_sources(previous_source, previous, old_snapshot, archive)
        extract_sources(source, revision, snapshot, archive)
        preserve_cn_changes(old_snapshot, VENDOR, snapshot)

        bundle = workspace / "bundle.js"
        subprocess.run([
            sys.executable, str(ROOT / "scripts/cinemana/bundle.py"),
            "--source", str(snapshot / "src"), "--output", str(bundle),
        ], check=True)
        logo = snapshot / "public/logo.png"
        if not logo.is_file():
            raise SystemExit("C2 snapshot has no provider logo.")

        for name in TREES:
            destination = VENDOR / name
            if (snapshot / name).is_dir():
                if destination.exists():
                    shutil.rmtree(destination)
                shutil.copytree(snapshot / name, destination)
            else:
                shutil.copyfile(snapshot / name, destination)
        shutil.copyfile(bundle, ASSETS / "bundle.js")
        shutil.copyfile(logo, ASSETS / "logo.png")
        LOCK.write_text(revision + "\n")
        print(f"C2/main {previous} -> {revision}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--local-source", type=Path, help="Use a local checkout of C2 for testing")
    refresh(parser.parse_args().local_source)
