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

        snapshot = workspace / "snapshot"
        snapshot.mkdir()
        archive = workspace / "sources.tar"
        archive.write_bytes(git(source, "archive", revision, "--", *TREES))
        with tarfile.open(archive) as tar:
            for entry in tar.getmembers():
                if not (entry.isdir() or entry.isfile()) or Path(entry.name).parts[0] not in TREES:
                    raise SystemExit(f"Unsupported C2 source entry: {entry.name}")
            tar.extractall(snapshot, filter="data")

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
