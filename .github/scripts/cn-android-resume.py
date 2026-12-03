"""Force-stop and resume a real download in the signed CN ARM64 APK.

This runs only on the disposable Android release-test container on GitHub.
A generated clip and subtitle are served over the adb reverse connection.
"""
import hashlib
import http.server
import json
import pathlib
import re
import shlex
import struct
import subprocess
import tempfile
import threading
import time
from urllib.parse import unquote, urlparse

PACKAGE = "com.nuvio.cn"
DATA = f"/data/user/0/{PACKAGE}"
SOURCE_TAG = '"cn-arm64-fixture"'
MOVIE_NAME = "cn-arm64-fixture.mp4"


def run(*arguments):
    return subprocess.run(arguments, check=True, text=True, capture_output=True, timeout=40).stdout.strip()


def adb(*arguments):
    return run("adb", "-s", "127.0.0.1:5555", *arguments)


def shell(command):
    return adb("shell", command)


def wait_for(description, predicate, seconds=100):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        result = predicate()
        if result:
            return result
        time.sleep(0.3)
    raise AssertionError(f"Timed out: {description}")


class MediaFixture(http.server.BaseHTTPRequestHandler):
    def log_message(self, *_args):
        pass

    def do_GET(self):
        if self.path == "/subtitle.srt":
            body = "1\n00:00:00,000 --> 00:00:00,900\nأهلاً\n".encode()
            self.send_response(200)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if self.path != "/media.mp4":
            self.send_error(404)
            return
        media = self.server.media
        requested = self.headers.get("Range", "")
        offset = 0
        if requested:
            match = re.fullmatch(r"bytes=(\d+)-", requested)
            if match is None or self.headers.get("If-Range") != SOURCE_TAG:
                self.send_error(412)
                return
            offset = int(match.group(1))
            if not 0 < offset < len(media):
                self.send_error(416)
                return
        self.server.offsets.append(offset)
        print(f"Fixture HTTP {'206' if offset else '200'}; start={offset}", flush=True)
        self.send_response(206 if offset else 200)
        if offset:
            self.send_header("Content-Range", f"bytes {offset}-{len(media)-1}/{len(media)}")
        self.send_header("ETag", SOURCE_TAG)
        self.send_header("Content-Length", str(len(media) - offset))
        self.end_headers()
        try:
            for position in range(offset, len(media), 32768):
                self.wfile.write(media[position:position + 32768])
                self.wfile.flush()
                time.sleep(0.03)
        except (BrokenPipeError, ConnectionResetError):
            pass


def prepare_media(path):
    run(
        "ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", "color=s=96x64:r=10",
        "-f", "lavfi", "-i", "sine=frequency=330", "-t", "1",
        "-c:v", "mpeg4", "-c:a", "aac", str(path),
    )
    # A valid MP4 free-space atom makes the transfer long enough to interrupt
    # on CI without needing a large media fixture in the repository.
    padding = 10 * 1024 * 1024
    with path.open("ab") as output:
        output.write(struct.pack(">I4s", padding + 8, b"free"))
        output.write(bytes(padding))
    return path.read_bytes()


def write_private_json(directory, path, data):
    owner = shell(f"stat -c %u {DATA}")
    assert owner.isdecimal(), owner
    local = directory / "device-record.json"
    local.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    remote_tmp = "/data/local/tmp/cn-fixture-record.json"
    destination = shlex.quote(path)
    parent = shlex.quote(str(pathlib.PurePosixPath(path).parent))
    adb("push", str(local), remote_tmp)
    shell(
        f"mkdir -p {parent} && cp {remote_tmp} {destination} && "
        f"chown {owner}:{owner} {parent} {destination} && "
        f"chmod 600 {destination} && restorecon -RF {parent} && rm {remote_tmp}"
    )


def seed_task(directory, port):
    if shell("id -u") != "0":
        adb("root")
        adb("wait-for-device")
    assert shell("id -u") == "0", "Fixture seeding requires a disposable Android runtime with root adb"
    shell(f"am force-stop {PACKAGE}")
    relative = hashlib.sha256(MOVIE_NAME.encode()).hexdigest() + ".json"
    record = f"{DATA}/files/download-transfers/{relative}"
    task = {
        "item": {
            "id": "android-arm64-resume-fixture",
            "contentType": "movie",
            "parentMetaId": "alwan.cinemana:800001",
            "parentMetaType": "movie",
            "videoId": "alwan.cinemana:800001",
            "title": "Cinemana CI fixture",
            "streamTitle": "Fixture",
            "providerName": "Cinemana",
            "providerAddonId": "addon:org.alwan.cinemana:https://cinemana.internal/manifest.json",
            "sourceUrl": f"http://127.0.0.1:{port}/media.mp4",
            "sourceSubtitles": [{
                "providerTrackId": "cn-arm64-ar",
                "containerLanguage": "ara",
                "language": "ara",
                "name": "عربية محسنة",
                "subtitleFormat": "srt",
                "url": f"http://127.0.0.1:{port}/subtitle.srt",
            }],
            "fileName": MOVIE_NAME,
            "status": "Downloading",
            "createdAtEpochMs": 1000,
            "updatedAtEpochMs": 1000,
            "cinemanaVariantKey": "cn-arm64-720p",
            "cinemanaProfile": 1,
        },
        "jobId": 8137,
        "generation": "8b7aa193-f6ec-4eab-8960-07dc02d60716",
    }
    write_private_json(directory, record, task)
    return record


def launch():
    component = shell(
        f"cmd package resolve-activity --brief -a android.intent.action.MAIN "
        f"-c android.intent.category.LAUNCHER {PACKAGE}"
    ).splitlines()[-1]
    assert component.startswith(PACKAGE + "/"), component
    result = shell(f"am start -W -n {shlex.quote(component)}")
    assert "Status: ok" in result, result


def private_part_size():
    command = (
        f"find {DATA}/files/Cinemana/work -name video.input.part -type f "
        "-exec stat -c %s '{}' ';' 2>/dev/null; true"
    )
    out = shell(command)
    return int(out) if out.isdecimal() else 0


def test_resume(server, directory):
    port = server.server_address[1]
    record = seed_task(directory, port)
    adb("reverse", f"tcp:{port}", f"tcp:{port}")
    launch()

    before = wait_for("written video bytes before force stop", lambda: (
        size if (size := private_part_size()) >= 512 * 1024 else None
    ))
    assert before < len(server.media)
    shell(f"am force-stop {PACKAGE}")
    assert not shell(f"pidof {PACKAGE} || true"), "Force stop did not terminate the APK process"
    retained = private_part_size()
    assert before <= retained < len(server.media), (before, retained)
    print(f"Android force stop retained {retained} partial bytes", flush=True)
    launch()
    offset = wait_for("a nonzero HTTP range after app reopen", lambda: next(
        (value for value in list(server.offsets) if value > 0), None
    ))
    assert offset == retained, (offset, retained)

    item = wait_for("the APK to publish the remuxed MKV", lambda: completed(record))
    uri = item["localFileUri"]
    assert uri.startswith("file:"), uri
    file = shell(f"realpath {shlex.quote(unquote(urlparse(uri).path))}")
    roots = (f"{DATA}/files/Cinemana", f"/data/data/{PACKAGE}/files/Cinemana")
    assert any(pathlib.PurePosixPath(file).is_relative_to(root) for root in roots) and file.endswith(".mkv"), file
    output = directory / "result.mkv"
    adb("pull", file, str(output))
    streams = json.loads(run(
        "ffprobe", "-v", "error", "-show_streams", "-of", "json", str(output),
    ))["streams"]
    assert {stream["codec_type"] for stream in streams} == {"video", "audio", "subtitle"}
    subtitle = next(stream for stream in streams if stream["codec_type"] == "subtitle")
    assert subtitle["tags"]["language"] == "ara", subtitle
    assert subtitle["tags"]["title"] == "عربية محسنة", subtitle
    print(
        f"Android ARM64 verified {output.stat().st_size} bytes of MKV with video, audio "
        f"and {subtitle['tags']['language']} subtitle '{subtitle['tags']['title']}'",
        flush=True,
    )
    recover_mkv_checkpoint(server, directory, record, item, output)
    adb("reverse", "--remove", f"tcp:{port}")


def completed(record):
    item = json.loads(shell(f"cat {record}"))["item"]
    if item["status"] == "Failed":
        raise AssertionError(f"Transfer failed: {item.get('errorMessage')}")
    return item if item["status"] == "Completed" else None


def recover_mkv_checkpoint(server, directory, record, item, output):
    # Simulate the durable state after publication but before the native journal
    # and Android acknowledge it. The MP4 source and temporary MKV are gone.
    shell(f"am force-stop {PACKAGE}")
    root = f"{DATA}/files/Cinemana/work/data/cnm_recovery"
    capsule, = shell(f"find {root} -maxdepth 1 -name '*.json' -type f").splitlines()
    capsule_arg = shlex.quote(capsule)
    journal = json.loads(shell(f"cat {capsule_arg}"))
    receipt = journal["mux"]["Done"]["receipt"]
    assert receipt["sha256"] == hashlib.sha256(output.read_bytes()).hexdigest()
    journal["mux"] = {"Prepared": {"attempt": journal["next_attempt"] - 1, "receipt": receipt}}
    write_private_json(directory, capsule, journal)
    transfer = json.loads(shell(f"cat {record}"))
    transfer["item"].update(status="Downloading", localFileUri=None, downloadedBytes=0)
    write_private_json(directory, record, transfer)

    requests_before = tuple(server.offsets)
    launch()
    recovered = wait_for("recovery adopts the existing MKV", lambda: completed(record))
    assert recovered["localFileUri"] == item["localFileUri"]
    saved = json.loads(shell(f"cat {capsule_arg}"))
    assert saved["mux"] == {"Done": {"receipt": receipt}}
    assert tuple(server.offsets) == requests_before, "Recovery needlessly downloaded the video again"
    print("Android ARM64 committed an interrupted MKV publication without re-downloading", flush=True)


def main():
    with tempfile.TemporaryDirectory(prefix="cn-arm64-fixture-") as storage:
        directory = pathlib.Path(storage)
        with http.server.ThreadingHTTPServer(("127.0.0.1", 0), MediaFixture) as server:
            server.media = prepare_media(directory / "fixture.mp4")
            server.offsets = []
            worker = threading.Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                test_resume(server, directory)
            finally:
                server.shutdown()
                worker.join()


if __name__ == "__main__":
    main()
