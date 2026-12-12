"""Force-stop and resume a real download in the signed CN ARM64 APK.

This runs only on the disposable Android release-test container on GitHub.
A generated clip and subtitle are served over the adb reverse connection.
"""
import argparse
from contextlib import ExitStack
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
import xml.etree.ElementTree as ET
from urllib.parse import unquote, urlparse

PACKAGE = "com.nuvio.cn"
DATA = f"/data/user/0/{PACKAGE}"
SHARED = "/sdcard/Download/cn"
RECOVERY = f"{SHARED}/work/data/cnm_recovery/cn"
SOURCE_TAG = '"cn-arm64-fixture"'
MOVIE_NAME = "cn-arm64-fixture.mp4"
SEARCH_MOVIE = "Fixture movie result"
SEARCH_SERIES = "Fixture series result"
SEARCH_DISCOVER = "Fixture Discover title"
DOWNLOAD_WORK_ID = "alwan.cinemana:898998"
DOWNLOAD_EPISODE_ID = "alwan.cinemana:898996"
DOWNLOAD_WORK = "000 Paused UI fixture"
LIST_WORK_ID = "test.cn.list:series"
LIST_WORK = "List appearance fixture"
LIST_EPISODE_COUNT = 20
PLAYER_FIXTURE_ID = "alwan.cinemana:800100"
PLAYER_FIXTURE_EPISODE_ID = "alwan.cinemana:800101"
PLAYER_FIXTURE_STREAM_ONLY_ID = "alwan.cinemana:800109"
PLAYER_FIXTURE_FONT_ID = "custom-3d0db1ea-54fa-4278-97a2-11412ba19c1d"
PLAYER_FIXTURE_ASS_LINE = "Sample ASS dialogue — هذه جملة عربية لاختبار الخط"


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


def force_stop():
    # A pending WorkManager SystemJobService bind can race with the first stop.
    # Keep the package stopped until the background launch has settled.
    for _ in range(4):
        shell(f"am force-stop --user 0 {PACKAGE}")
        time.sleep(0.5)
        if not shell(f"pidof {PACKAGE} || true"):
            return
    raise AssertionError(f"Android restarted CN while force-stopping: {shell(f'pidof {PACKAGE} || true')}")


class MediaFixture(http.server.BaseHTTPRequestHandler):
    def log_message(self, *_args):
        pass

    def send_json(self, payload):
        body = json.dumps(payload).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        path = urlparse(self.path).path
        if path.startswith("/player-fixture/"):
            self.player_fixture(unquote(path))
            return
        if path == "/list-fixture/manifest.json":
            self.send_json({
                "id": "test.cn.list", "version": "1.0.0", "name": "List fixture provider",
                "description": "Episode metadata for the list appearance fixtures",
                "resources": ["meta"], "types": ["series", "movie"], "catalogs": [],
                "idPrefixes": ["test.cn.list:"],
            })
            return
        if unquote(path) == f"/list-fixture/meta/series/{LIST_WORK_ID}.json":
            self.send_json({"meta": {
                "id": LIST_WORK_ID, "type": "series", "name": LIST_WORK,
                "imdbRating": "9.1", "behaviorHints": {"defaultVideoId": f"{LIST_WORK_ID}:1"},
                "videos": [
                    {"id": f"{LIST_WORK_ID}:{i}", "title": f"List episode {i:02d}", "season": 1,
                     "episode": i, "rating": 7.6 if i == 1 else None}
                    for i in range(1, LIST_EPISODE_COUNT + 1)
                ],
            }})
            return
        if path == "/download-fixture/manifest.json":
            self.send_json({
                "id": "test.cn.download", "version": "1.0.0", "name": "Download UI fixture",
                "description": "Known seasons for a downloaded title", "resources": ["meta"],
                "types": ["series"], "catalogs": [], "idPrefixes": ["alwan.cinemana:89899"],
            })
            return
        if unquote(path) == f"/download-fixture/meta/series/{DOWNLOAD_WORK_ID}.json":
            self.send_json({"meta": {
                "id": DOWNLOAD_WORK_ID, "type": "series", "name": "Offline download details",
                "description": "Title details selected from a download fixture.",
                "behaviorHints": {"defaultVideoId": "alwan.cinemana:898997"},
                "videos": [
                    {"id": "alwan.cinemana:898997", "title": "First season", "season": 1, "episode": 1},
                    {"id": DOWNLOAD_EPISODE_ID, "title": "Requested episode", "season": 2, "episode": 3},
                ],
            }})
            return
        if path.startswith("/search-fixture/"):
            print(f"Search fixture request: {path}", flush=True)
        if path == "/search-fixture/manifest.json":
            self.send_json({
                "id": "test.cn.search", "version": "1.0.0", "name": "Fixture provider",
                "description": "Android search UI fixture", "resources": ["catalog", "meta"],
                "types": ["movie", "series"],
                "catalogs": [
                    {"type": kind, "id": "fixture", "name": "Fixture catalog", "extra": [{"name": "search"}]}
                    for kind in ("movie", "series")
                ],
            })
            return
        match = re.fullmatch(r"/search-fixture/catalog/(movie|series)/fixture(?:/(.+))?\.json", path)
        if match:
            kind, extra = match.groups()
            name = SEARCH_DISCOVER if not extra else SEARCH_MOVIE if kind == "movie" else SEARCH_SERIES
            metas = [{
                "id": f"test.cn.search:{kind}", "type": kind, "name": name,
                "releaseInfo": "2024", "imdbRating": "8.3",
            }]
            if extra and kind == "series":
                metas.extend({"id": f"test.cn.search:series-{i}", "type": kind,
                              "name": f"Scroll fixture {i:02d}", "releaseInfo": "2024"} for i in range(1, 13))
            self.send_json({"metas": metas})
            return
        if path.startswith("/search-fixture/meta/series/"):
            identity = unquote(path.rsplit("/", 1)[-1].removesuffix(".json"))
            suffix = identity.rsplit("-", 1)[-1]
            title = f"Scroll fixture {int(suffix):02d}" if suffix.isdecimal() else SEARCH_SERIES
            self.send_json({"meta": {
                "id": identity, "type": "series", "name": title,
                "description": "Fixture search detail", "releaseInfo": "2024",
            }})
            return
        if path == "/ordered/missing.ass":
            self.server.failed_sidecar_attempts += 1
            self.send_response(200)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        if self.path in ("/subtitle.srt", "/subtitle.ass", "/subtitle-large.ass", "/ordered/held.srt"):
            if self.path == "/ordered/held.srt":
                self.server.ordered_subtitle_release.wait(timeout=45)
            body = "1\n00:00:00,000 --> 00:00:00,900\nأهلاً\n".encode()
            if self.path.endswith(".ass"):
                body = self.server.large_ass if path == "/subtitle-large.ass" else self.server.ass
            self.send_response(200)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if self.path == "/failure":
            self.send_error(418)
            self.server.failure_requested.set()
            return
        ordered = self.path.startswith("/ordered/")
        if self.path not in ("/media.mp4", "/flaky.mp4") and not ordered:
            self.send_error(404)
            return
        media = self.server.media
        requested = self.headers.get("Range", "")
        offset = 0
        if requested:
            match = re.fullmatch(r"bytes=(\d+)-", requested)
            if match is None or self.headers.get("If-Range") not in (None, SOURCE_TAG):
                self.send_error(412)
                return
            offset = int(match.group(1))
            if not 0 < offset < len(media):
                self.send_error(416)
                return
        flaky = self.path == "/flaky.mp4"
        offsets = self.server.flaky_offsets if flaky else self.server.offsets
        if ordered:
            self.server.ordered_requests.append((self.path, offset))
        else:
            offsets.append(offset)
        print(f"Fixture {self.path}: HTTP {'206' if offset else '200'}; start={offset}", flush=True)
        self.send_response(206 if offset else 200)
        if offset:
            self.send_header("Content-Range", f"bytes {offset}-{len(media)-1}/{len(media)}")
        self.send_header("ETag", SOURCE_TAG)
        self.send_header("Content-Length", str(len(media) - offset))
        self.end_headers()
        try:
            end = 512 * 1024 if flaky and len(offsets) == 1 else len(media)
            for position in range(offset, end, 32768):
                self.wfile.write(media[position:position + 32768])
                self.wfile.flush()
                if self.path in self.server.ordered_video_gates and position + 32768 == 512 * 1024:
                    stalled, release = self.server.ordered_video_gates[self.path]
                    stalled.set()
                    release.wait(timeout=35)
                time.sleep(0.03)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def player_fixture(self, path):
        base = f"http://127.0.0.1:{self.server.server_port}/player-fixture"
        if path == "/player-fixture/manifest.json":
            self.send_json({
                "id": "test.cn.player", "version": "1.0.0", "name": "Player fixture provider",
                "resources": ["meta", "stream", "subtitles"], "types": ["series"], "catalogs": [],
                "idPrefixes": ["alwan.cinemana:8001"],
            })
        elif path == f"/player-fixture/meta/series/{PLAYER_FIXTURE_ID}.json":
            self.send_json({"meta": {
                "id": PLAYER_FIXTURE_ID, "type": "series", "name": "CP fixture",
                "videos": [
                    {"id": PLAYER_FIXTURE_EPISODE_ID, "title": "Downloaded fixture episode",
                     "season": 1, "episode": 1, "released": "2025-01-01T00:00:00.000Z"},
                    {"id": PLAYER_FIXTURE_STREAM_ONLY_ID, "title": "Stream-only fixture episode",
                     "season": 1, "episode": 2, "released": "2025-01-01T00:00:00.000Z"},
                ],
            }})
        elif path in {f"/player-fixture/stream/series/{episode}.json" for episode in (
            PLAYER_FIXTURE_EPISODE_ID, PLAYER_FIXTURE_STREAM_ONLY_ID,
        )}:
            self.send_json({"streams": [{"title": "HTTP subtitle fixture", "url": f"{base}/playback.mkv"}]})
        elif re.fullmatch(
            rf"/player-fixture/subtitles/series/{re.escape(PLAYER_FIXTURE_STREAM_ONLY_ID)}(?:/.*)?\.json", path,
        ):
            self.send_json({"subtitles": [{"id": "HTTP-ASS", "url": f"{base}/sidecar", "lang": "ara"}]})
        elif path == "/player-fixture/sidecar":
            body = self.server.ass
            self.send_response(200)
            self.send_header("Content-Type", "text/plain")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        elif path == "/player-fixture/playback.mkv":
            media = self.server.media
            requested = self.headers.get("Range")
            match = re.fullmatch(r"bytes=(\d+)-(\d*)", requested or "")
            start, end = 0, len(media) - 1
            if match:
                start = int(match.group(1))
                if match.group(2):
                    end = min(int(match.group(2)), end)
            if start > end:
                self.send_error(416)
                return
            self.send_response(206 if match else 200)
            self.send_header("Content-Type", "video/x-matroska")
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(end - start + 1))
            if match:
                self.send_header("Content-Range", f"bytes {start}-{end}/{len(media)}")
            self.end_headers()
            try:
                self.wfile.write(media[start:end + 1])
            except (BrokenPipeError, ConnectionResetError):
                pass
            print(f"Player fixture: media at byte {start}", flush=True)
        else:
            self.send_error(404)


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


def write_private_text(directory, path, text):
    owner = shell(f"stat -c %u {DATA}")
    assert owner.isdecimal(), owner
    local = directory / "device-record.json"
    local.write_text(text, encoding="utf-8")
    remote_tmp = "/data/local/tmp/cn-fixture-record.json"
    destination = shlex.quote(path)
    parent = shlex.quote(str(pathlib.PurePosixPath(path).parent))
    adb("push", str(local), remote_tmp)
    shell(
        f"mkdir -p {parent} && cp {remote_tmp} {destination} && "
        f"chown {owner}:{owner} {parent} {destination} && "
        f"chmod 600 {destination} && restorecon -RF {parent} && rm {remote_tmp}"
    )


def write_private_json(directory, path, data):
    write_private_text(directory, path, json.dumps(data, ensure_ascii=False))


def require_fixture_root():
    if shell("id -u") != "0":
        adb("root")
        adb("wait-for-device")
    assert shell("id -u") == "0", "Fixture seeding requires a disposable Android runtime with root adb"


def seed_task(directory, port, file_name=MOVIE_NAME, job_id=8137):
    force_stop()
    relative = hashlib.sha256(file_name.encode()).hexdigest() + ".json"
    record = f"{DATA}/files/download-transfers/{relative}"
    task = {
        "item": {
            "id": "android-arm64-resume-fixture",
            "contentType": "series",
            "parentMetaId": "alwan.cinemana:800001",
            "parentMetaType": "series",
            "videoId": "alwan.cinemana:800002",
            "seasonNumber": 2,
            "episodeNumber": 3,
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
            }, {
                "providerTrackId": "cn-arm64-und",
                "containerLanguage": "und",
                "language": "und",
                "name": "special",
                "subtitleFormat": "ass",
                "url": f"http://127.0.0.1:{port}/subtitle.ass",
            }],
            "fileName": file_name,
            "status": "Downloading",
            "createdAtEpochMs": 1000,
            "updatedAtEpochMs": 1000,
            "cinemanaVariantKey": "cn-arm64-720p",
            "cinemanaProfile": 1,
        },
        "jobId": job_id,
        "generation": "8b7aa193-f6ec-4eab-8960-07dc02d60716",
    }
    write_private_json(directory, record, task)
    return record


def launch():
    shell("input keyevent KEYCODE_WAKEUP")
    shell("wm dismiss-keyguard")
    component = shell(
        f"cmd package resolve-activity --brief -a android.intent.action.MAIN "
        f"-c android.intent.category.LAUNCHER {PACKAGE}"
    ).splitlines()[-1]
    assert component.startswith(PACKAGE + "/"), component
    result = shell(f"am start -W -n {shlex.quote(component)}")
    assert "Status: ok" in result, result
    if not shell(f"pidof {PACKAGE} || true"):
        open_downloads()
    wait_for("the CN process after launcher start", lambda: shell(f"pidof {PACKAGE} || true"), seconds=15)


def shared_part_size():
    command = (
        f"find {SHARED}/work -name video.mp4.part -type f "
        "-exec stat -c %s '{}' ';' 2>/dev/null; true"
    )
    out = shell(command)
    return int(out) if out.isdecimal() else 0


def test_resume(server, directory, notifications_only=False):
    port = server.server_address[1]
    record = seed_task(directory, port)
    initial = json.loads(shell(f"cat {record}"))
    initial["item"].update(
        status="Failed", errorMessage="startForegroundService() not allowed due to mAllowStartForeground false",
    )
    write_private_json(directory, record, initial)
    _, release_video = server.ordered_video_gates["/media.mp4"] = (threading.Event(), threading.Event())
    adb("reverse", f"tcp:{port}", f"tcp:{port}")
    launch()

    wait_for("notification requesting unrestricted battery access", lambda: f"0|{PACKAGE}|841103|" in shell("cmd notification list"))
    assert not server.offsets, server.offsets
    assert shared_part_size() == 0
    tap_download_notification("Background downloads need access", "يلزم السماح بالتنزيل في الخلفية")
    wait_for("the reminder opens the download list", library_download_items)
    print("Battery optimization blocked the transfer; tapping its reminder opened Library Downloads", flush=True)
    shell(f"cmd deviceidle whitelist +{PACKAGE}")

    before = wait_for("written video bytes before force stop", lambda: (
        size if (size := shared_part_size()) >= 512 * 1024 else None
    ))
    assert before < len(server.media)
    print("Recovered an existing foreground-service denial without manually resuming the episode", flush=True)
    wait_for("one aggregate active transfer notification", lambda: f"0|{PACKAGE}|841101|" in shell("cmd notification list"))
    tap_download_notification("S02 E03 Cinemana CI fixture")
    staged_subtitles = wait_for("both named subtitle files in shared work", lambda: (
        paths if len(paths := shell(f"find {SHARED}/work -name '*subtitle for*' -type f").splitlines()) == 2 else None
    ))
    assert len(staged_subtitles) == 2, staged_subtitles
    assert any(path.endswith(".ass") for path in staged_subtitles)
    work_dir = shlex.quote(str(pathlib.PurePosixPath(staged_subtitles[0]).parent))
    assert not shell(f"find {DATA}/files/Cinemana/work -name 'video.input.part' 2>/dev/null || true")
    print("Video partial and both subtitle files are in Download/cn/work", flush=True)
    force_stop()
    release_video.set()
    capsule, = shell(f"find {RECOVERY} -maxdepth 1 -name '*.json' -type f").splitlines()
    journal = json.loads(shell(f"cat {shlex.quote(capsule)}"))
    retained = shared_part_size()
    assert before <= retained < len(server.media), (before, retained)
    print(f"Android force stop retained {retained} partial bytes", flush=True)
    launch()
    offset = wait_for("a nonzero HTTP range after app reopen", lambda: next(
        (value for value in list(server.offsets) if value > 0), None
    ))
    assert offset == retained - 65536, (offset, retained)
    print(f"Verified 64 KiB overlap before appending to {retained} retained bytes", flush=True)

    item = wait_for("the APK to publish the remuxed MKV", lambda: completed(record))
    wait_for("the separate completion notification after MKV publication", lambda: (
        f"0|{PACKAGE}|841102|" in shell("cmd notification list")
    ))
    tap_node("Library", "المكتبة")
    tap_node("Groups", "المجموعات")
    tap_download_notification("Ready to watch (1)", "جاهزة للمشاهدة (1)")
    print("Active and completed notifications opened Library Downloads and selected Items", flush=True)
    if notifications_only:
        adb("reverse", "--remove", f"tcp:{port}")
        return
    uri = item["localFileUri"]
    assert uri.startswith("file:"), uri
    file = shell(f"realpath {shlex.quote(unquote(urlparse(uri).path))}")
    root = shell(f"realpath {SHARED}")
    assert pathlib.PurePosixPath(file).is_relative_to(root) and file.endswith(".mkv"), file
    assert pathlib.PurePosixPath(file).parts[-3:-1] == ("Cinemana CI fixture", "Season 2 Cinemana CI fixture"), file
    assert pathlib.PurePosixPath(file).name == "Cinemana CI fixture S02 E03.mkv", file
    output = directory / "result.mkv"
    adb("pull", file, str(output))
    streams = json.loads(run(
        "ffprobe", "-v", "error", "-show_streams", "-of", "json", str(output),
    ))["streams"]
    assert {stream["codec_type"] for stream in streams} == {"video", "audio", "subtitle"}
    subtitles = {stream["tags"]["title"]: stream for stream in streams if stream["codec_type"] == "subtitle"}
    assert set(subtitles) == {"عربية محسنة", "special"}, subtitles
    subtitle = subtitles["عربية محسنة"]
    assert subtitle["tags"]["language"] == "ara", subtitle
    assert subtitles["special"]["tags"].get("language", "und") == "und"
    assert subtitles["special"]["codec_name"] == "ass", subtitles
    print(
        f"Android ARM64 verified {output.stat().st_size} bytes of MKV with video, audio "
        f"and {subtitle['tags']['language']} subtitle '{subtitle['tags']['title']}'",
        flush=True,
    )
    wait_for("remove temporary video, subtitles and recovery only after the MKV receipt", lambda: (
        not shell(f"test -d {work_dir} && echo still || true")
        and not shell(f"test -f {shlex.quote(capsule)} && echo still || true")
    ))
    print("CN committed the final shared MKV and cleaned its temporary MP4 and subtitles", flush=True)
    journal["output"] = str(pathlib.PurePosixPath(file).relative_to(root))
    recover_mkv_checkpoint(server, directory, record, item, output, capsule, journal)
    verify_automatic_retry(server, directory, port)
    verify_ordered_batch(server, directory, port)
    verify_bandwidth_mode(server, directory, port)
    verify_no_sub(directory, port)
    adb("reverse", "--remove", f"tcp:{port}")
    return output


def completed(record):
    item = json.loads(shell(f"cat {record}"))["item"]
    if item["status"] == "Failed":
        raise AssertionError(f"Transfer failed: {item.get('errorMessage')}")
    return item if item["status"] == "Completed" else None


def verify_automatic_retry(server, directory, port):
    record = seed_task(directory, port, file_name="cn-flaky-fixture.mp4", job_id=8138)
    transfer = json.loads(shell(f"cat {record}"))
    transfer["item"].update(
        id="android-arm64-flaky-fixture",
        cinemanaVariantKey="cn-arm64-flaky",
        videoId="alwan.cinemana:800003",
        episodeNumber=4,
        sourceSubtitles=[],
        sourceUrl=f"http://127.0.0.1:{port}/flaky.mp4",
    )
    write_private_json(directory, record, transfer)
    launch()
    wait_for("the initial flaky video request", lambda: server.flaky_offsets, seconds=25)
    wait_for("automatic retry after the server closes the video response", lambda: completed(record))
    attempts = tuple(server.flaky_offsets)
    assert attempts == (0, 512 * 1024 - 65536), attempts
    force_stop()
    launch()
    assert completed(record)
    assert tuple(server.flaky_offsets) == attempts
    print("A dropped response was retried from the saved overlap on the same URL and completed only once", flush=True)


def verify_recover_old_subtitle_failure(server, directory, port):
    record = seed_task(directory, port, file_name="legacy-ass-fixture.mp4", job_id=8345)
    transfer = json.loads(shell(f"cat {record}"))
    item = transfer["item"]
    item.update(
        id="legacy-ass-fixture", videoId="alwan.cinemana:800045", episodeNumber=45,
        cinemanaVariantKey="legacy-ass-fixture", status="Failed",
        errorMessage="Cinemana returned an incomplete download response",
        downloadedBytes=len(server.media), totalBytes=len(server.media),
    )
    item["sourceSubtitles"][0]["url"] = f"http://127.0.0.1:{port}/verified-subtitle-must-not-be-fetched.srt"
    item["sourceSubtitles"][1]["url"] = f"http://127.0.0.1:{port}/subtitle-large.ass"
    transfer["retryCount"] = 8
    transfer["retryOnRecovery"] = False
    write_private_json(directory, record, transfer)

    identity = dict(provider="cinemana", work=item["parentMetaId"], video=item["videoId"],
                    variant="profile:1:legacy-ass-fixture")
    digest = hashlib.sha256(b"cn-download-identity-v1")
    for part in identity.values():
        encoded = part.encode()
        digest.update(struct.pack(">Q", len(encoded)))
        digest.update(encoded)
    token = digest.hexdigest()
    tracks = [
        dict(provider="cinemana", track=track["providerTrackId"], language=track["containerLanguage"])
        for track in sorted(item["sourceSubtitles"], key=lambda entry: entry["providerTrackId"])
    ]
    arabic = directory / "verified-arabic.srt"
    arabic.write_text("1\n00:00:00,000 --> 00:00:00,900\nأهلاً\n", encoding="utf-8")
    arabic_bytes = arabic.read_bytes()
    journal = dict(
        version=1, order=999999, next_attempt=4, intent="Run",
        spec=dict(identity=identity, title=item["title"], season=2, episode=45, subtitles=tracks, export_mkv=True),
        video={"Done": {"receipt": {"bytes": len(server.media), "sha256": hashlib.sha256(server.media).hexdigest()}}},
        subtitles=[{"Done": {"receipt": {"bytes": len(arabic_bytes), "sha256": hashlib.sha256(arabic_bytes).hexdigest()}}},
                   "Failed"],
        mux="Pending",
    )
    local = directory / "legacy-ass-journal.json"
    local.write_text(json.dumps(journal))
    shell(f"mkdir -p {SHARED}/work/{token} {RECOVERY}")
    adb("push", str(directory / "fixture.mp4"), f"{SHARED}/work/{token}/video.mp4")
    adb("push", str(arabic), f"{SHARED}/work/{token}/subtitle-0.srt")
    adb("push", str(local), f"{RECOVERY}/{token}.json")
    requests_before = tuple(server.offsets)
    launch()
    migrated = wait_for("legacy subtitle failure finishes after app startup",
                        lambda: (state if (state := json.loads(shell(f"cat {record}"))["item"])["status"] == "Completed" else None))
    assert migrated.get("cinemanaOmittedSubtitles", 0) == 0
    assert tuple(server.offsets) == requests_before, "Recovery re-downloaded an already verified video"
    published = directory / "recovered-large-ass.mkv"
    adb("pull", unquote(urlparse(migrated["localFileUri"]).path), str(published))
    codecs = run("ffprobe", "-v", "error", "-select_streams", "s", "-show_entries",
                 "stream=codec_name", "-of", "csv=p=0", str(published)).splitlines()
    assert sorted(codecs) == ["ass", "subrip"], codecs
    print("A legacy failed record reopened on startup, used its staged MP4 and merged the large ASS without fetching the video", flush=True)


def verify_no_sub(directory, port):
    record = seed_task(directory, port)
    transfer = json.loads(shell(f"cat {record}"))
    transfer["item"].update(
        id="android-arm64-unsubtitled",
        cinemanaVariantKey="cn-arm64-no-sub",
        sourceSubtitles=[],
    )
    write_private_json(directory, record, transfer)
    shell(f"pm revoke {PACKAGE} android.permission.POST_NOTIFICATIONS")
    launch()
    item = wait_for("unsubtitled Cinemana episode", lambda: completed(record))
    path = pathlib.PurePosixPath(unquote(urlparse(item["localFileUri"]).path))
    assert path.parts[-3:] == (
        "Cinemana CI fixture", "Season 2 (No Sub) Cinemana CI fixture",
        "(No Sub) Cinemana CI fixture S02 E03.mkv",
    ), path
    print("Unsubtitled episode finished with notification permission denied and used the CP-style No Sub folder", flush=True)


def verify_bandwidth_mode(server, directory, port):
    record = seed_task(directory, port, file_name="cn-bandwidth-fixture.mp4", job_id=8320)
    transfer = json.loads(shell(f"cat {record}"))
    transfer["item"].update(
        id="android-arm64-bandwidth-fixture", videoId="alwan.cinemana:830050",
        cinemanaVariantKey="cn-arm64-bandwidth", episodeNumber=50, sourceSubtitles=[],
    )
    write_private_json(directory, record, transfer)
    prefs = f"{DATA}/shared_prefs/cn_download_limits.xml"
    old = shell(f"cat {prefs} 2>/dev/null || true")
    zero = '<int name="download_share" value="0" />'
    write_private_text(directory, prefs, f'<map>{zero}<boolean name="full_download_speed" value="false" /></map>')
    before = tuple(server.offsets)
    log = f"{SHARED}/work/log/cn-downloads.log"
    starts = lambda: int(shell(f"grep -c ' Video started$' {log} || true") or 0)
    starts_before = starts()
    launch()
    wait_for("the video worker to wait at the zero-percent setting", lambda: starts() > starts_before)
    assert tuple(server.offsets) == before, server.offsets
    assert completed(record) is None
    force_stop()
    write_private_text(directory, prefs, f"<map>{zero}</map>")
    launch()
    wait_for("default full-speed mode to override zero percent", lambda: completed(record))
    assert tuple(server.offsets) == (*before, 0), server.offsets
    force_stop()
    write_private_text(directory, prefs, old or "<map />")
    print("Zero percent held without a video request when smart mode was saved; default full-speed mode released it", flush=True)


def verify_ordered_batch(server, directory, port, subtitle_repair=False):
    profile = 2  # Keep the fixture's batch record separate from the active profile's admission worker.
    batch = "cn-arm64-ordered"
    path = f"{DATA}/files/cn-batches/{profile}.json"
    requests = []
    records = {}
    for index, (season, episode) in enumerate(((2, 1), (1, 50), (1, 1)), start=1):
        key = f"s{season}e{episode}"
        record = seed_task(directory, port, file_name=f"ordered-{key}.mp4", job_id=8310 + index)
        transfer = json.loads(shell(f"cat {record}"))
        transfer["generation"] = f"ordered-{key}"
        video_id = f"alwan.cinemana:{830000 + index}"
        transfer["item"].update(
            id=f"ordered-fixture-{key}", title="Ordered CI fixture", videoId=video_id,
            seasonNumber=season, episodeNumber=episode, cinemanaProfile=profile,
            cinemanaOrderedBatch=batch, cinemanaQueued=True, sourceSubtitles=[],
            sourceUrl=f"http://127.0.0.1:{port}/ordered/{key}.mp4",
        )
        if key == "s1e1":
            transfer["item"]["sourceSubtitles"] = [{
                "providerTrackId": "ordered-held", "language": "ara", "containerLanguage": "ara",
                "name": "Arabic", "subtitleFormat": "srt", "url": f"http://127.0.0.1:{port}/ordered/held.srt",
            }]
        if subtitle_repair and key == "s1e50":
            transfer["item"]["sourceSubtitles"] = [{
                "providerTrackId": "ordered-good-ar", "language": "ara", "containerLanguage": "ara",
                "name": "Arabic", "subtitleFormat": "srt", "url": f"http://127.0.0.1:{port}/subtitle.srt",
            }, {
                "providerTrackId": "ordered-missing-ass", "language": "und", "containerLanguage": "und",
                "name": "special", "subtitleFormat": "ass", "url": f"http://127.0.0.1:{port}/ordered/missing.ass",
            }]
        write_private_json(directory, record, transfer)
        records[key] = record
        requests.append(dict(id=video_id, title=key, season=season, episode=episode,
                             thumbnail=None, height=240, exact=True, outcome="Queued"))
    requests[-1]["outcome"] = "Pending"
    admission = dict(id=batch, profile=profile, metaId="alwan.cinemana:830000", type="series",
                     title="Ordered CI fixture", poster=None, background=None, logo=None,
                     orderEpisodes=True, requests=requests)
    write_private_json(directory, path, admission)
    launch()
    time.sleep(3)
    assert not server.ordered_requests, server.ordered_requests
    force_stop()
    requests[-1]["outcome"] = "Queued"
    write_private_json(directory, path, admission)
    launch()
    first = "/ordered/s1e1.mp4"
    second = "/ordered/s1e50.mp4"
    third = "/ordered/s2e1.mp4"
    try:
        for route in (first, second):
            assert server.ordered_video_gates[route][0].wait(timeout=25), server.ordered_requests
        if subtitle_repair:
            prefix = r"\d[\d.,]*\s+[A-Za-z]+[^\r\n]{0,40}—\s*"
            def notification_starts_with_sizes():
                dump = shell("dumpsys notification --noredact")
                return all(re.search(prefix + f"S01 E{episode} Ordered CI fixture", dump) for episode in ("01", "50"))
            wait_for("both active notification lines list size before season and episode",
                     notification_starts_with_sizes, seconds=8)
            print("Verified both grouped download notification rows begin with the download size", flush=True)
        stop = shell(f"cmd jobscheduler timeout -u 0 -n androidx.work.systemjobscheduler {PACKAGE} || true")
        print(f"JobScheduler while episode 1 is active: {stop}", flush=True)
        time.sleep(3)
        assert server.ordered_requests == [(first, 0), (second, 0)], server.ordered_requests
        active = json.loads(shell(f"cat {records['s1e1']}"))["item"]
        assert active["status"] == "Downloading" and not active.get("cinemanaRetrying", False), active
        server.ordered_video_gates[first][1].set()
        wait_for("the third video while the first still cannot make MKV", lambda: (third, 0) in server.ordered_requests)
        assert server.ordered_requests == [(first, 0), (second, 0), (third, 0)], server.ordered_requests
        assert completed(records["s1e1"]) is None
        assert not server.ordered_subtitle_release.is_set()
        print("Two ordered videos ran in parallel; the third began after the first MP4 and before the first MKV", flush=True)
    finally:
        for _, release in server.ordered_video_gates.values():
            release.set()
        server.ordered_subtitle_release.set()
    wait_for("ordered transfers finishing", lambda: all(completed(record) for record in records.values()))
    assert server.ordered_requests == [(f"/ordered/{key}.mp4", 0) for key in ("s1e1", "s1e50", "s2e1")], server.ordered_requests
    if subtitle_repair:
        repaired = completed(records["s1e50"])
        assert repaired.get("cinemanaOmittedSubtitles") == 1, repaired.get("cinemanaOmittedSubtitles")
        assert server.failed_sidecar_attempts == 2, server.failed_sidecar_attempts
        published = directory / "repaired-order.mkv"
        adb("pull", unquote(urlparse(repaired["localFileUri"]).path), str(published))
        tracks = run("ffprobe", "-v", "error", "-select_streams", "s", "-show_entries",
                     "stream_tags=language", "-of", "csv=p=0", str(published))
        assert tracks == "ara", tracks
        print("An empty ASS response retried once, retained the Arabic track and did not hold up later videos", flush=True)
    print("Ordered batch waited for admission and started S1E1, S1E50, S2E1 in order without restarting either video", flush=True)


def recover_mkv_checkpoint(server, directory, record, item, output, capsule, journal):
    # Recreate a process death after the rename and before the library receipt.
    force_stop()
    capsule_arg = shlex.quote(capsule)
    receipt = {"bytes": output.stat().st_size, "sha256": hashlib.sha256(output.read_bytes()).hexdigest()}
    journal["mux"] = {"Prepared": {"attempt": journal["next_attempt"] - 1, "receipt": receipt}}
    source = directory / "capsule.json"
    source.write_text(json.dumps(journal))
    adb("push", str(source), capsule)
    index = hashlib.sha256(item["id"].encode()).hexdigest() + ".json"
    shell(f"rm {SHARED}/work/data/cn_library/{index}")
    transfer = json.loads(shell(f"cat {record}"))
    transfer["item"].update(status="Downloading", localFileUri=None, downloadedBytes=0)
    write_private_json(directory, record, transfer)

    requests_before = tuple(server.offsets)
    launch()
    recovered = wait_for("recovery adopts the existing MKV", lambda: completed(record))
    assert recovered["localFileUri"] == item["localFileUri"]
    wait_for("recovery commits the library receipt before cleanup", lambda: (
        shell(f"test -s {SHARED}/work/data/cn_library/{index} && echo indexed || true")
        and not shell(f"test -e {capsule_arg} && echo pending || true")
    ))
    assert tuple(server.offsets) == requests_before, "Recovery needlessly downloaded the video again"
    print("Android ARM64 committed an interrupted MKV publication without re-downloading", flush=True)


def seed_local_profile(directory):
    user_id = "8b7aa193-f6ec-4eab-8960-07dc02d60716"
    profile = {
        "id": user_id, "user_id": user_id, "profile_index": 1,
        "name": "CI profile", "avatar_color_hex": "#16A085",
    }
    payload = {
        "userId": user_id, "profiles": [profile], "activeProfileIndex": 1,
        "hasEverSelectedProfile": True, "rememberLastProfileEnabled": True,
    }
    for file, key, value in (
        ("nuvio_auth", "anonymous_user_id", user_id),
        ("nuvio_profile_cache", "profile_payload", json.dumps(payload)),
    ):
        prefs = ET.Element("map")
        ET.SubElement(prefs, "string", {"name": key}).text = value
        data = ET.tostring(prefs, encoding="unicode")
        write_private_text(directory, f"{DATA}/shared_prefs/{file}.xml", data)


def hierarchy():
    # The system can return no hierarchy during splash or picker transitions.
    xml = shell(
        "rm -f /data/local/tmp/cn-ui.xml; "
        "uiautomator dump /data/local/tmp/cn-ui.xml >/dev/null 2>&1 && "
        "cat /data/local/tmp/cn-ui.xml 2>/dev/null || true"
    )
    return ET.fromstring(xml) if xml else ET.Element("hierarchy")


def verify_direct_profile_start(directory, port):
    # The workflow installed this APK on a fresh Android container; no profile was seeded.
    prefs = f"{DATA}/shared_prefs/nuvio_profile_cache.xml"
    storage_prefs = f"{DATA}/shared_prefs/cn_storage_prompt.xml"
    original_prompt = shell(f"cat {storage_prefs} 2>/dev/null || true")
    skip_storage = ("Continue without permission", "المتابعة دون منح الإذن")
    last_labels = set()

    def at_home():
        nonlocal last_labels
        last_labels = {
            node.get(attr)
            for node in hierarchy().iter("node") if node.get("package") == PACKAGE
            for attr in ("text", "content-desc")
        } - {None, ""}
        if last_labels.intersection(skip_storage):
            tap_node(*skip_storage, seconds=10)
            return False
        return (
            bool(last_labels.intersection({"Home", "الرئيسية"}))
            and bool(last_labels.intersection({"Search", "بحث", "البحث"}))
            and not last_labels.intersection({"Who's watching?", "من يشاهد؟"})
        )

    def read_profile_payload():
        root = ET.fromstring(shell(f"cat {prefs}"))
        return json.loads(root.find("./string[@name='profile_payload']").text)

    launch()
    try:
        wait_for("Home without a profile picker on the unseeded install", at_home, seconds=85)
    except AssertionError:
        print("Screen labels:", sorted(last_labels), flush=True)
        print("Profile cache exists:", bool(shell(f"test -s {prefs} && echo yes || true")), flush=True)
        raise
    original = read_profile_payload()
    assert original["activeProfileIndex"] == 1
    assert len(original["profiles"]) == 1
    assert original["profiles"][0]["profile_index"] == 1
    assert original["profiles"][0]["name"] in ("Guest", "ضيف")
    assert original["userId"] and original["profiles"][0]["user_id"] == original["userId"]
    force_stop()
    launch()
    wait_for("Home with the persisted guest after relaunch", at_home, seconds=65)
    assert read_profile_payload() == original

    force_stop()
    original["profiles"].append({
        **original["profiles"][0], "profile_index": 2, "name": "Existing local profile",
        "cn_automatic_guest": False,
    })
    original["activeProfileIndex"] = 2
    original["rememberLastProfileEnabled"] = False
    xml = ET.Element("map")
    ET.SubElement(xml, "string", {"name": "profile_payload"}).text = json.dumps(original)
    write_private_text(directory, prefs, ET.tostring(xml, encoding="unicode"))
    launch()
    wait_for("Home with two local profiles and the second active", at_home, seconds=65)
    assert read_profile_payload() == original
    print("Fresh launch created one Guest, relaunch reused it, and two profiles retained the existing active profile", flush=True)
    failures = []
    try:
        for check in (
            lambda: verify_download_deep_link_navigation(directory),
            verify_library_downloads_tab,
            lambda: verify_search_history(directory, port),
            verify_categories_tab,
        ):
            try:
                check()
            except AssertionError as error:
                print(f"Navigation check failed: {error}", flush=True)
                failures.append(error)
                force_stop()
                launch()
        return AssertionError("; ".join(map(str, failures))) if failures else None
    finally:
        force_stop()
        write_private_text(directory, storage_prefs, original_prompt or "<map />")


def verify_search_history(directory, port):
    path = f"{DATA}/shared_prefs/nuvio_search_history.xml"
    addons_path = f"{DATA}/shared_prefs/nuvio_addons.xml"
    theme_path = f"{DATA}/shared_prefs/nuvio_theme_settings.xml"
    title = "Fixture opened title"
    other_title = "Fixture history from another profile"
    query = "fixture recent phrase"
    replay = "fixture replay phrase"
    original = {file: shell(f"cat {file} 2>/dev/null || true") or "<map />"
                for file in (path, addons_path, theme_path)}

    def seed_strings(file, values, from_current=False, flags=()):
        prefs = ET.fromstring(shell(f"cat {file}") if from_current else original[file])
        for key, value in values.items():
            existing = prefs.find(f"./*[@name='{key}']")
            if existing is not None:
                prefs.remove(existing)
            ET.SubElement(prefs, "string", {"name": key}).text = value
        for key in flags:
            existing = prefs.find(f"./*[@name='{key}']")
            if existing is not None:
                prefs.remove(existing)
            ET.SubElement(prefs, "boolean", {"name": key, "value": "true"})
        write_private_text(directory, file, ET.tostring(prefs, encoding="unicode"))

    def title_payload(name):
        return json.dumps([{"id": "test.cn.search:history", "type": "movie", "name": name,
                            "releaseInfo": "2024", "imdbRating": "8.3", "savedAtEpochMs": 0}])

    def nodes():
        return [node for node in hierarchy().iter("node") if node.get("package") == PACKAGE]

    def labels():
        return {value for node in nodes()
                for value in (node.get("text"), node.get("content-desc")) if value}

    def bounds(node):
        area = [int(value) for value in re.findall(r"\d+", node.get("bounds", ""))]
        return area if len(area) == 4 and area[0] < area[2] and area[1] < area[3] else None

    def title_bounds(name):
        for node in nodes():
            if name in (node.get("text") or ""):
                area = bounds(node)
                if area:
                    return area
        return None

    def search_idle():
        visible = labels()
        return visible & {"Recently opened titles", "الأعمال المفتوحة مؤخرًا"} and not (
            visible & {"Clear search", "مسح البحث"}
        )

    def search_focused():
        return any(node.get("focused") == "true" and node.get("class") == "android.widget.EditText" for node in nodes())

    def tap_search_tab():
        left, top, right, bottom = wait_for("Search navigation tab", lambda: next((
            bounds(node) for node in nodes() if node.get("content-desc") in ("Search", "بحث", "البحث") and bounds(node)
        ), None), seconds=20)
        shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")

    def card_bounds(name):
        cards = [bounds(node) for node in nodes() if node.get("clickable") == "true" and any(
            name in (child.get("text") or "") for child in node.iter("node")
        ) and bounds(node)]
        return max(cards, key=lambda area: area[2] - area[0], default=None)

    force_stop()
    adb("reverse", f"tcp:{port}", f"tcp:{port}")
    try:
        seed_strings(path, {
            "search_history_payload_2": json.dumps([query, replay]),
            "search_history_payload_1": json.dumps(["other profile query"]),
            "cn_opened_search_titles_2": title_payload(title),
            "cn_opened_search_titles_1": title_payload(other_title),
        })
        manifest_url = f"http://127.0.0.1:{port}/search-fixture/manifest.json"
        seed_strings(addons_path, {
            "installed_manifest_urls_1": manifest_url,
            "installed_manifest_urls_2": manifest_url,
        }, flags=("cinemana_provisioned_1", "cinemana_provisioned_2"))
        seed_strings(theme_path, {"selected_app_language": "ar"})
        launch()
        tap_node("Search", "بحث", "البحث")
        wait_for("opened title history replacing Discover",
                 lambda: labels() & {"Recently opened titles", "الأعمال المفتوحة مؤخرًا"}, seconds=35)
        assert not labels() & {"Discover", "استكشاف"}
        assert title_bounds(other_title) is None
        left, top, right, bottom = wait_for("saved search title", lambda: title_bounds(title), seconds=25)
        x, y = (left + right) // 2, (top + bottom) // 2
        shell(f"input swipe {x} {y} {x} {y} 850")
        wait_for("library and watched actions on search history", lambda: (
            (visible := labels()) & {"Add to library", "إضافة للمكتبة"} and
            visible & {"Mark as watched", "تحديد كمشاهد"}
        ), seconds=25)
        tap_node("Remove", "إزالة")
        wait_for("removed title no longer shown", lambda: title_bounds(title) is None, seconds=25)
        tap_node("Recent Searches", "عمليات البحث الأخيرة")
        assert "other profile query" not in labels()
        tap_node("Remove recent search", "إزالة البحث الأخير")
        wait_for("typed search removed independently",
                 lambda: query not in (visible := labels()) and replay in visible, seconds=25)
        tap_node(replay)
        wait_for("recent query replayed in the search bar",
                 lambda: replay in (visible := labels()) and visible & {"Clear search", "مسح البحث"}, seconds=25)
        _, top, _, bottom = wait_for("fixture result on the All page",
                                     lambda: title_bounds(SEARCH_SERIES), seconds=35)
        all_tab = wait_for("Arabic All tab", lambda: title_bounds("الكل"), seconds=15)
        movies_tab = wait_for("Arabic Movies tab", lambda: title_bounds("أفلام"), seconds=15)
        assert all_tab[0] > movies_tab[0], "The search selectors did not use right-to-left order"
        y = (top + bottom) // 2
        left, _, right, _ = title_bounds(replay)
        inset = (right - left) // 10
        shell(f"input swipe {left + inset} {y} {right - inset} {y} 320")
        wait_for("rightward swipe changed All to the Movies page",
                 lambda: title_bounds(SEARCH_MOVIE) and not title_bounds(SEARCH_SERIES), seconds=20)
        tap_node("مسلسلات")
        wait_for("Series selector shows its result", lambda: title_bounds(SEARCH_SERIES), seconds=20)
        assert title_bounds(SEARCH_MOVIE) is None
        assert "Fixture provider" not in labels()

        shell("input swipe 350 935 350 520 410")
        scrolled_title = "Scroll fixture 02"
        before = wait_for("scrolled search result", lambda: title_bounds(scrolled_title), seconds=25)
        tap_node(scrolled_title)
        wait_for("opened Search result details", lambda: (
            scrolled_title in (visible := labels())
            and visible & {"Back", "رجوع"}
            and not visible & {"Clear search", "مسح البحث"}
        ), seconds=35)
        shell("input keyevent KEYCODE_BACK")
        wait_for("Back from detail kept the current Search query", lambda: (
            replay in (visible := labels()) and visible & {"Clear search", "مسح البحث"}
        ), seconds=25)
        after = wait_for("Back preserved the visible scrolled result", lambda: title_bounds(scrolled_title), seconds=20)
        assert abs(before[1] - after[1]) <= 8, (before, after)
        tap_node("Recent Searches", "عمليات البحث الأخيرة")
        tap_node(replay)
        wait_for("replaying a query from below returned to the first result", lambda: title_bounds(SEARCH_SERIES), seconds=25)
        print(f"Back restored the series result at y={after[1]} (started at {before[1]}); replay restarted at the first row", flush=True)
        shell("input keyevent KEYCODE_BACK")
        wait_for("Back from results cleared the query and stayed on Search", search_idle, seconds=25)
        shell("input keyevent KEYCODE_BACK")
        wait_for("Back from empty Search returned Home", lambda: any(
            node.get("content-desc") in ("Home", "الرئيسية") and node.get("selected") == "true" for node in nodes()
        ), seconds=25)

        tap_search_tab()
        tap_node("Recent Searches", "عمليات البحث الأخيرة")
        tap_node(replay)
        wait_for("query before reselecting Search", lambda: replay in labels(), seconds=25)
        tap_search_tab()
        wait_for("reselecting filled Search cleared the query and focus",
                 lambda: search_idle() and not search_focused(), seconds=25)
        tap_search_tab()
        wait_for("reselecting empty Search focused the text field", search_focused, seconds=25)
        shell("input text fixture%snew")
        wait_for("typing a new query opened at the first result", lambda: (
            "fixture new" in labels() and title_bounds(SEARCH_SERIES)
        ), seconds=25)
        print("Back preserved details navigation and cleared results before Home; reselect reset filled Search and focused empty Search", flush=True)

        force_stop()
        compact_titles = [
            {"id": f"test.cn.search:{index}", "type": "movie", "name": f"Compact {index}",
             "releaseInfo": "2024", "imdbRating": "8.3", "savedAtEpochMs": 0}
            for index in (1, 2)
        ]
        seed_strings(path, {
            "cn_vertical_search_layout_2": json.dumps({"cardHeightDp": 64, "cardSpacingDp": 0, "metadataFontPercent": 0}),
            "cn_opened_search_titles_2": json.dumps(compact_titles),
        }, from_current=True)
        launch()
        tap_search_tab()
        first = wait_for("compact first card", lambda: card_bounds("Compact 1"), seconds=25)
        second = wait_for("compact second card", lambda: card_bounds("Compact 2"), seconds=25)
        density = int(re.findall(r"\d+", shell("wm density"))[-1])
        assert abs(first[3] - first[1] - 64 * density / 160) <= 1, (first, density)
        assert first[3] == second[1], (first, second)
        assert not labels() & {"IMDb", "8.3", "2024"}
        print("Compact cards honored 64 dp height, zero gap and hidden metadata", flush=True)

        tap_node("Recent Searches", "عمليات البحث الأخيرة")
        tap_node("Clear all recent searches", "حذف سجل عمليات البحث الأخيرة")
        tap_node("Yes", "نعم")
        wait_for("typed history cleared without deleting opened titles", lambda: (
            (visible := labels()) & {"No recent searches yet.", "لا توجد عمليات بحث حديثة."}
        ), seconds=25)
        tap_node("Clear all recently opened titles", "حذف سجل الأعمال المفتوحة مؤخرًا")
        tap_node("Yes", "نعم")
        tap_node("Close sheet", "Dismiss sheet", "إغلاق الورقة")
        wait_for("opened history empty", lambda: (
            (visible := labels()) & {"Titles you open from search will appear here.", "تظهر هنا الأعمال التي تفتحها من نتائج البحث."}
        ), seconds=25)
        print("Reopening preserved the series list offset; history replay reset it; both histories cleared independently", flush=True)

        force_stop()
        seed_strings(path, {"cn_vertical_search_layout_2": json.dumps({"enabled": False})}, from_current=True)
        launch()
        tap_node("Search", "بحث", "البحث")
        wait_for("horizontal fallback restored the Discover catalog",
                 lambda: title_bounds(SEARCH_DISCOVER), seconds=40)
        assert not labels() & {"Recent Searches", "عمليات البحث الأخيرة", "Recently opened titles", "الأعمال المفتوحة مؤخرًا"}
        print("Search verified profile-scoped histories, native actions, replay, right-to-left result paging and Discover fallback", flush=True)
    except AssertionError:
        print("Search fixture screen (text, description, selected, bounds):", [
            tuple(node.get(attr) for attr in ("text", "content-desc", "selected", "bounds"))
            for node in nodes() if node.get("text") or node.get("content-desc")
        ], flush=True)
        raise
    finally:
        force_stop()
        for file, value in original.items():
            write_private_text(directory, file, value)
        adb("reverse", "--remove", f"tcp:{port}")
        launch()


def verify_download_deep_link_navigation(directory):
    path = f"{DATA}/shared_prefs/nuvio_theme_settings.xml"
    original = shell(f"cat {path} 2>/dev/null || true")
    prefs = ET.fromstring(original or "<map />")
    values = {
        "nav_bar_style_2": ("string", "expanded"),
        "cn_nav_bar_always_visible_2": ("boolean", "true"),
        "cn_nav_bar_always_remember_2": ("boolean", "true"),
    }
    for key, (tag, value) in values.items():
        existing = prefs.find(f"./*[@name='{key}']")
        if existing is not None:
            prefs.remove(existing)
        item = ET.SubElement(prefs, tag, {"name": key})
        if tag == "boolean":
            item.set("value", value)
        else:
            item.text = value

    def home_tab():
        nodes = [node for node in hierarchy().iter("node") if node.get("package") == PACKAGE]
        account = any(node.get("content-desc") in ("Account", "الحساب") for node in nodes)
        if not account:
            return None
        for node in nodes:
            if node.get("content-desc") in ("Home", "الرئيسية"):
                bounds = [int(value) for value in re.findall(r"\d+", node.get("bounds", ""))]
                if len(bounds) == 4 and bounds[1] < bounds[3]:
                    return bounds
        return None

    force_stop()
    write_private_text(directory, path, ET.tostring(prefs, encoding="unicode"))
    try:
        launch()
        expanded = wait_for("expanded bar and Account tab on Home", home_tab, seconds=45)
        open_downloads()
        wait_for("deep link opened Library Downloads", library_download_items)
        wait_for("expanded root bar in Library Downloads", lambda: home_tab() == expanded, seconds=35)
        tap_node("Home", "الرئيسية")
        tap_node("Library", "المكتبة")
        wait_for("Downloads remembered after returning to Library", library_download_items)
        enable_library_notifications()
        tap_node("Notifications", "الإشعارات")
        open_downloads()
        wait_for("reopening the link from Notifications selected Library Downloads", library_download_items)
        print("The Downloads link opened the Library root and switched from Notifications to Downloads", flush=True)
    finally:
        force_stop()
        write_private_text(directory, path, original or "<map />")
        launch()


def verify_library_downloads_tab():
    tap_node("Library", "المكتبة")
    tap_node("Groups", "المجموعات")
    tap_node("Create group", "إنشاء مجموعة")
    tap_node("Group name", "اسم المجموعة")
    shell("input text Fixture%spersonal%sgroup")
    wait_for("group name typed", lambda: any(
        node.get("text") == "Fixture personal group" for node in hierarchy().iter("node")
    ), seconds=15)
    tap_node("Done", "تم")
    wait_for("group created from the default Downloads tab", lambda: any(
        node.get("text") == "Fixture personal group" for node in hierarchy().iter("node")
    ), seconds=20)
    tap_node("Download settings", "إعدادات التنزيلات")
    tap_node("Group appearance", "شكل المجموعات")
    wait_for("group appearance settings", lambda: any(
        node.get("content-desc") in ("Groups per row", "المجموعات في كل صف")
        for node in hierarchy().iter("node")
    ), seconds=20)
    tap_node("Back", "رجوع")
    tap_node("Done", "تم")
    tap_node("Home", "الرئيسية")
    print("Library opened Downloads by default, created a group and exposed its appearance settings", flush=True)


def verify_categories_tab():
    home = ("Home", "الرئيسية")
    categories = ("Categories", "الأقسام")
    search = ("Search", "بحث", "البحث")

    def category_navigation_bounds():
        nodes = [node for node in hierarchy().iter("node") if node.get("package") == PACKAGE]
        positions = []
        for labels in (home, categories, search):
            matches = []
            for node in nodes:
                if node.get("text") not in labels and node.get("content-desc") not in labels:
                    continue
                bounds = [int(value) for value in re.findall(r"\d+", node.get("bounds", ""))]
                if len(bounds) == 4 and bounds[0] < bounds[2] and bounds[1] < bounds[3]:
                    matches.append((bounds[3], bounds))
            if not matches:
                return False
            positions.append(max(matches)[1])
        return positions

    buttons = wait_for("Home, Categories and Search tabs", category_navigation_bounds, seconds=35)
    first, second, third = ((left + right) // 2 for left, _, right, _ in buttons)
    assert min(first, third) < second < max(first, third), (first, second, third)
    print("Categories is between Home and Search in the Nuvio navigation bar", flush=True)
    _, top, _, bottom = buttons[1]
    shell(f"input tap {second} {(top + bottom) // 2}")
    last_labels = set()
    last_category_nodes = []

    def category_index_state():
        nonlocal last_labels, last_category_nodes
        nodes = [node for node in hierarchy().iter("node") if node.get("package") == PACKAGE]
        last_labels = {node.get(attr) for node in nodes for attr in ("text", "content-desc")} - {None, ""}
        last_category_nodes = [
            (node.get("text"), node.get("content-desc"), node.get("selected"), node.get("bounds"))
            for node in nodes if node.get("text") in categories or node.get("content-desc") in categories
        ]
        if last_labels.intersection({"اكشن", "أكشن", "Action"}):
            return "live"
        if last_labels.intersection({
            "Couldn’t load Cinemana categories.", "Couldn't load Cinemana categories.", "تعذّر تحميل أقسام سينمانا.",
        }):
            return "network-unavailable"
        return None

    try:
        state = wait_for("Categories shows its native list or an actionable source error", category_index_state, seconds=70)
    except AssertionError:
        print("Category screen labels:", sorted(last_labels), flush=True)
        print("Categories nodes (text, description, selected, bounds):", last_category_nodes, flush=True)
        raise
    if state == "live":
        tap_node("اكشن", "أكشن", "Action")
        tap_node("Series", "مسلسلات")
        tap_node("Descending", "تنازلي")
        tap_node("Ascending", "تصاعدي")
        shell("input keyevent KEYCODE_BACK")
        wait_for("navigation returned to the same category grid", category_index_state, seconds=30)
    print(f"Category index: {state}", flush=True)
    tap_node(*home)


def tap_node(*labels, seconds=40):
    last_nodes = []

    def visible_node():
        nonlocal last_nodes
        last_nodes = list(hierarchy().iter("node"))
        for node in last_nodes:
            if any(node.get(attr) in labels for attr in ("text", "content-desc", "resource-id")):
                bounds = [int(value) for value in re.findall(r"\d+", node.get("bounds", ""))]
                if len(bounds) == 4 and bounds[0] < bounds[2] and bounds[1] < bounds[3]:
                    return bounds
        return None

    try:
        left, top, right, bottom = wait_for(f"Android control {labels}", visible_node, seconds)
    except AssertionError:
        for node in last_nodes:
            if node.get("text") or node.get("content-desc"):
                print(node.get("package"), node.get("text"), node.get("content-desc"), flush=True)
        raise
    shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")


def settings_has_focus():
    focused = shell("dumpsys window | grep mCurrentFocus || true")
    return "com.android.settings" in focused.lower()


def open_storage_settings():
    allow = ("Allow storage access", "السماح بالوصول إلى التخزين")
    download_settings = ("Download settings", "إعدادات التنزيلات")

    def entry():
        labels = {node.get(attr) for node in hierarchy().iter("node") for attr in ("text", "content-desc")}
        if labels.intersection(allow):
            return "prompt"
        if labels.intersection(download_settings):
            return "download settings"
        return None

    from_download_settings = wait_for("storage prompt or Library download settings", entry) == "download settings"
    if from_download_settings:
        tap_node(*download_settings)
        tap_node("Cinemana download settings", "إعدادات تنزيل سينمانا")
    tap_node(*allow)
    wait_for("Android app file access settings", settings_has_focus, 20)
    return from_download_settings


def leave_storage_settings():
    shell("input keyevent BACK")
    wait_for("CN after leaving storage settings", lambda: not settings_has_focus(), 20)


def grant_storage():
    from_download_settings = open_storage_settings()
    tap_node("Allow access to manage all files", "Allow access to all files")
    wait_for("all-files grant for CN", lambda: "allow" in shell(
        f"cmd appops get {PACKAGE} MANAGE_EXTERNAL_STORAGE",
    ))
    leave_storage_settings()
    if from_download_settings:
        open_downloads()
        wait_for("return to Library Downloads after allowing storage", library_download_items, seconds=20)


def write_cp_fixture(directory, output, shared, player_variants=None, position_ms=46000):
    def number(value):
        return struct.pack(">i", value)

    def text(value):
        encoded = value.encode()
        return number(len(encoded)) + encoded

    def value(field):
        return b"\x03" + text(field) if isinstance(field, str) else b"\x06" + number(field)

    def table(database, name, columns, rows):
        return (
            text(database) + text(name) + number(len(columns)) + b"".join(map(text, columns))
            + number(len(rows)) + b"".join(value(field) for row in rows for field in row)
        )

    proofs = f"{shared}/work/data/mkv-proofs"
    shell(f"mkdir -p {proofs}")
    variants = player_variants or [(1, 1, "720p", output), (1, 2, "720p", output)]
    paths = []
    for season, episode, _, media in variants:
        folder = f"{shared}/CP fixture/Season {season}" if season is not None else f"{shared}/CP film fixture"
        shell(f"mkdir -p {shlex.quote(folder)}")
        path = f"{folder}/Episode {episode}.mkv" if episode is not None else f"{folder}/Film.mkv"
        adb("push", str(media), path)
        paths.append(path)
    # CP proofs refer to their original Cinemana root, even if the media was moved.
    stable_paths = [f"/storage/emulated/0/Cinemana/{path.removeprefix(shared + '/')}" for path in paths]
    for index, stable_path in enumerate(stable_paths if player_variants else stable_paths[:1], 1):
        proof = directory / f"cncpfixture{index:02d}.path"
        proof.write_text(stable_path + "\n")
        adb("push", str(proof), f"{proofs}/{proof.name}")

    items = table("local", "CinemanaDownloadItem",
                  ("id", "rootEpisode", "title", "season", "episodeNumber", "qualityName", "path", "downloadTaskId"),
                  [(str(800100 + index), "800100" if season is not None else str(800100 + index),
                    "CP fixture" if season is not None else "CP film fixture",
                    str(season) if season is not None else "", str(episode) if episode is not None else "",
                    quality, path, -index)
                   for index, (path, (season, episode, quality, _)) in enumerate(zip(stable_paths, variants), 1)])
    transfers = table("downloads", "Downloads", ("external_id", "task_id", "path", "status", "size_bytes"),
                      [(str(800100 + index), -index, path, -3, media.stat().st_size)
                       for index, (path, (_, _, _, media)) in enumerate(zip(stable_paths, variants), 1)])
    archive = directory / "library.v1.bin"
    prefs = number(1) + text("ca1_continue106") + number(len(stable_paths))
    for episode, path in enumerate(stable_paths, 1):
        watch = json.dumps({
            "version": "1", "position": position_ms, "duration": 120000,
            "updated": int(time.time() * 1000), "local_path": path,
        })
        prefs += text(str(800100 + episode)) + value(watch)
    payload = struct.pack(">qi", int(time.time() * 1000), 1) + number(2) + items + transfers + prefs
    encoded = b"CNM{" + number(1) + number(len(payload)) + hashlib.sha256(payload).digest() + payload
    archive.write_bytes(encoded)
    adb("push", str(archive), f"{shared}/work/data/{archive.name}.previous")
    archive.write_bytes(encoded[:-4])
    adb("push", str(archive), f"{shared}/work/data/{archive.name}")


def open_downloads():
    shell(f"am start -W -a android.intent.action.VIEW -d nuvio://downloads -p {PACKAGE}")


def enable_library_notifications():
    def labels():
        return {node.get("text") for node in hierarchy().iter("node") if node.get("package") == PACKAGE}

    notifications = {"Notifications", "الإشعارات"}
    downloads = {"Downloads", "التنزيلات"}
    assert not labels().intersection(downloads | notifications), "single-tab Library should have no chip row"
    tap_node("Library settings", "إعدادات المكتبة")
    tap_node(*notifications)
    shell("input keyevent KEYCODE_BACK")
    wait_for("enabling Notifications exposes both Library tabs", lambda: (
        labels().intersection(downloads) and labels().intersection(notifications)
    ))
    print("Verified downloads-only layout and opt-in Library tabs", flush=True)


def library_download_items():
    labels = {node.get("text") for node in hierarchy().iter("node") if node.get("package") == PACKAGE}
    return all(labels.intersection(choices) for choices in (
        {"Library", "المكتبة"}, {"Items", "العناصر"}, {"Groups", "المجموعات"},
    )) and not labels.intersection({"Create group", "إنشاء مجموعة"})


def tap_download_notification(*titles):
    shell("cmd statusbar expand-notifications")
    tap_node(*titles, seconds=25)
    wait_for("notification opened Library Downloads Items", library_download_items, seconds=35)


def verify_batch_checkpoint(directory):
    # Use an unavailable exact quality on the last request. The runner may be
    # unable to reach Cinemana; in that case persisting a retry is also correct.
    def episode(episode_id, number, outcome):
        return {
            "id": f"alwan.cinemana:{episode_id}", "title": f"Fixture episode {number}",
            "season": 1, "episode": number, "thumbnail": None,
            "height": 12345, "exact": True, "attempts": int(outcome != "Pending"), "outcome": outcome,
        }

    requests = [episode(i, i, "Queued" if i <= 66 else "Existing") for i in range(1, 220)]
    requests.append(episode(3072530, 220, "Pending"))
    path = f"{DATA}/files/cn-batches/1.json"
    force_stop()
    write_private_json(directory, path, {
        "id": "arm64-batch-checkpoint", "profile": 1, "metaId": "alwan.cinemana:3072530",
        "type": "series", "title": "ARM64 batch checkpoint", "poster": None,
        "background": None, "logo": None, "requests": requests,
    })
    open_downloads()

    def resumed():
        result = json.loads(shell(f"cat {path}"))
        return result if result["requests"][-1].get("attempts", 0) else None

    result = wait_for("automatic retry or resolution of the last saved link", resumed, seconds=80)
    assert result["requests"][:-1] == requests[:-1], "The app repeated a recorded episode"
    assert result["requests"][-1].get("outcome", "Pending") in ("Pending", "Unavailable"), result["requests"][-1]
    if result["requests"][-1].get("outcome", "Pending") == "Pending":
        wait_for("waiting for the saved link to be retried", lambda: resumed().get("waitingToRetry"), seconds=20)
    print("After force-stop, Android restored a 220-episode batch and picked up only the unfinished request", flush=True)


def prepare_shared_storage(directory):
    shell(f"am force-stop {PACKAGE}")
    seed_local_profile(directory)
    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS")
    open_downloads()
    open_storage_settings()
    print("CN's first-run button opened the app's Android all-files permission screen", flush=True)
    leave_storage_settings()
    assert not shell(f"test -e {SHARED} && echo exists || true")
    print("Leaving the permission off did not create the Download/cn root", flush=True)
    grant_storage()
    wait_for("automatic shared work creation", lambda: shell(f"test -d {SHARED}/work && echo yes || true"))


def verify_shared_storage_restore(directory, output, apk, server):
    shared = SHARED
    downloads = f"{DATA}/shared_prefs/nuvio_downloads.xml"
    watch = f"{DATA}/shared_prefs/nuvio_watch_progress.xml"
    wait_for("publication of the shared CN MKV and its receipt", lambda: shell(
        f"find {shared}/work/data/cn_library -name '*.json' 2>/dev/null || true",
    ))
    assert shell(f"test -d {shlex.quote(shared + '/Cinemana CI fixture/Season 2 Cinemana CI fixture')} && echo yes") == "yes"
    print("Published into the CP-style work and named season hierarchy", flush=True)
    wait_for("public storage diagnostics", lambda: shell(
        f"grep storage_granted {shared}/work/log/download-events.log 2>/dev/null || true",
    ))
    wait_for("automatic local account backup", lambda: shell(
        f"test -s {shared}/work/data/local-account/account.bin && echo yes || true",
    ))
    account = f"{shared}/work/data/local-account/account.bin"
    assert shell(f"head -c 4 {account}") == "CNML"
    assert not shell(f"find {shared}/work/data/local-account -name '*.zip'")
    print("CN synchronized account.bin in CP CNML format without ZIP", flush=True)
    write_cp_fixture(directory, output, shared)

    assert "Success" in adb("uninstall", PACKAGE)
    assert not shell(f"test -d {DATA} && echo exists || true"), "Private app data survived uninstall"
    shell(f"cp {account} {account}.bak")
    shell(f"printf corrupt > {account}")
    assert "Success" in adb("install", "-g", str(apk))
    shell(f"cmd deviceidle whitelist +{PACKAGE}")
    open_downloads()
    assert "android-arm64-resume-fixture" not in shell(f"cat {downloads} 2>/dev/null || true")
    grant_storage()
    wait_for("restored local profile from account.bin.bak immediately after the storage grant", lambda: shell(
        f"grep -l 'CI profile' {DATA}/shared_prefs/nuvio_profile_cache.xml 2>/dev/null || true",
    ))

    def downloads_with(identity):
        payload = shell(f"cat {downloads} 2>/dev/null || true")
        return payload if identity in payload else None

    wait_for("portable CN download after reinstall", lambda: downloads_with("android-arm64-resume-fixture"))
    print("Reinstalled APK restored the profile from account.bin.bak and CN media from Download/cn", flush=True)
    restored = wait_for("CP download from the previous valid archive", lambda: downloads_with("alwan.cinemana:800101"))
    assert "alwan.cinemana:800102" not in restored, "CP file without a proof was imported"
    assert "file:///storage/emulated/" in restored, "Restored downloads did not use the shared filesystem"
    wait_for("watch progress attached to the verified CP episode", lambda: shell(
        f"grep -l 'alwan.cinemana:800101' {watch} 2>/dev/null || true",
    ))
    payload = shell(f"cat {watch}")
    assert "46000" in payload and "alwan.cinemana:800102" not in payload
    print("Reinstall and a new permission restored CN media, verified CP media and 46000ms of watch progress", flush=True)

    # A failed request needs its own scheduler identity after importing completed jobs.
    port = server.server_address[1]
    adb("reverse", f"tcp:{port}", f"tcp:{port}")
    record = seed_task(directory, port, file_name="cn-arm64-failure.mp4", job_id=8138)
    task = json.loads(shell(f"cat {record}"))
    task["item"]["id"] = "android-arm64-http-failure"
    task["item"]["parentMetaId"] = "alwan.cinemana:800199"
    task["item"]["videoId"] = "alwan.cinemana:800199"
    task["item"]["sourceUrl"] = f"http://127.0.0.1:{port}/failure"
    task["item"]["sourceSubtitles"] = []
    write_private_json(directory, record, task)
    launch()
    wait_for("the failing transfer to reach its HTTP fixture", server.failure_requested.is_set, seconds=100)
    wait_for("public HTTP failure diagnostics before any MKV is produced", lambda: shell(
        f"grep -E 'transfer_failed_http_418' {shared}/work/log/download-events.log 2>/dev/null || true",
    ))
    print("Failed HTTP transfer wrote its reason to the chosen folder", flush=True)


def verify_library_file_deletion():
    force_stop()
    launch()
    tap_node("Library", "المكتبة")
    tap_node("Groups", "المجموعات")

    def group_menu(title):
        for node in hierarchy().iter("node"):
            children = list(node.iter("node"))
            if not any(child.get("text") == title for child in children):
                continue
            menus = [child for child in children if child.get("content-desc") in ("Group actions", "خيارات المجموعة")]
            if len(menus) != 1:
                continue
            region = [int(value) for value in re.findall(r"\d+", menus[0].get("bounds", ""))]
            if len(region) == 4 and region[0] < region[2] and region[1] < region[3]:
                return region
        return None

    def open_group_menu(title):
        left, top, right, bottom = wait_for(f"group actions for {title}", lambda: group_menu(title), seconds=30)
        shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")

    cp = f"{SHARED}/CP fixture/Season 1/Episode 1.mkv"
    cn = f"{SHARED}/Cinemana CI fixture"
    assert shell(f"test -s {shlex.quote(cp)} && test -d {shlex.quote(cn)} && echo ready") == "ready"
    open_group_menu("CP fixture")
    tap_node("Remove group only", "حذف المجموعة فقط")
    tap_node("Yes", "نعم")
    wait_for("group hidden without deleting the CP download", lambda: group_menu("CP fixture") is None, seconds=25)
    assert shell(f"test -s {shlex.quote(cp)} && echo kept") == "kept"

    tap_node("Select downloads to delete", "تحديد التنزيلات للحذف")
    tap_node("Select all", "تحديد الكل")
    delete_selected = wait_for("selected group delete count", lambda: next((
        node.get("text") for node in hierarchy().iter("node")
        if re.fullmatch(r"(Delete|حذف) \([1-9]\d*\)", node.get("text", ""))
    ), None), seconds=25)
    tap_node(delete_selected)
    tap_node("Delete group and downloads", "حذف المجموعة مع تنزيلاتها")
    tap_node("Yes", "نعم")
    wait_for("last fixture file removed its season and work folders",
             lambda: shell(f"test ! -e {shlex.quote(cn)} && echo deleted || true"), seconds=40)
    assert shell(f"test -s {shlex.quote(cp)} && test -d {SHARED}/work/data && echo kept") == "kept"
    print("Group-only removal kept the CP file; bulk file deletion removed the empty work and kept unrelated folders", flush=True)


def verify_download_interactions(directory, port, reliability=False):
    def labels():
        return {value for node in hierarchy().iter("node")
                for value in (node.get("text"), node.get("content-desc")) if value}

    def failed_episodes():
        visible = labels()
        return {name for name in ("Requested episode", "First season")
                if any(name in label for label in visible)}

    def long_press_fixture():
        def bounds():
            for node in hierarchy().iter("node"):
                if node.get("text") == DOWNLOAD_WORK:
                    return [int(value) for value in re.findall(r"\d+", node.get("bounds", ""))]
            return None

        left, top, right, bottom = wait_for("fixture card for long press", bounds, seconds=25)
        x, y = (left + right) // 2, (top + bottom) // 2
        shell(f"input swipe {x} {y} {x} {y} 800")

    def tap_detail_control(*names, toward_episodes):
        width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm size"))[-1])
        for _ in range(7):
            found = []
            for node in hierarchy().iter("node"):
                if node.get("text") not in names and node.get("content-desc") not in names:
                    continue
                bounds = [int(value) for value in re.findall(r"\d+", node.get("bounds", ""))]
                if len(bounds) == 4:
                    left, top, right, bottom = bounds
                    if left < right and top < bottom:
                        found.append(((left + right) // 2, (top + bottom) // 2))
            for x, y in found:
                # The floating navigation bar can cover nodes that UIAutomator
                # still reports as visible. Bring the control above that bar.
                if height * 0.16 < y < height * 0.76:
                    shell(f"input tap {x} {y}")
                    return
            move_up = found[0][1] >= height * 0.76 if found else toward_episodes
            a, b = height * 3 // 4, height * 42 // 100
            if not move_up:
                a, b = b, a
            shell(f"input swipe {width // 2} {a} {width // 2} {b} 420")
        raise AssertionError(f"Couldn't bring the detail control into view: {names}; {sorted(labels())}")

    force_stop()
    prefs_base = f"{DATA}/shared_prefs"
    downloads_path = f"{prefs_base}/nuvio_downloads.xml"
    addons_path = f"{prefs_base}/nuvio_addons.xml"
    original = {path: shell(f"cat {path} 2>/dev/null || true") or "<map />"
                for path in (downloads_path, addons_path)}
    downloads = ET.fromstring(original[downloads_path])
    stored = downloads.find("./string[@name='downloads_payload_1']")
    assert stored is not None, "Fixture profile did not restore its download payload"
    payload = json.loads(stored.text)
    payload["items"].append({
        "id": "paused-ui-fixture", "contentType": "series", "parentMetaType": "series",
        "parentMetaId": DOWNLOAD_WORK_ID, "videoId": DOWNLOAD_EPISODE_ID,
        "title": DOWNLOAD_WORK, "seasonNumber": 2, "episodeNumber": 3,
        "streamTitle": "240p", "providerName": "Cinemana",
        "providerAddonId": "addon:org.alwan.cinemana:https://cinemana.internal/manifest.json",
        "sourceUrl": f"http://127.0.0.1:{port}/media.mp4", "fileName": "paused-ui-fixture.mp4",
        "status": "Paused", "createdAtEpochMs": 1, "updatedAtEpochMs": 1,
        "cinemanaVariantKey": "fixture-240p", "cinemanaProfile": 1,
    })
    if reliability:
        # Two legacy entries for one episode must survive upgrading. The
        # completed entry provides the existing episode's Downloads action.
        local_media = f"{DATA}/files/downloads/navigation-ui-fixture.mkv"
        cp_media = f"{SHARED}/CP fixture/Season 1/Episode 1.mkv"
        owner = shell(f"stat -c %u {DATA}")
        shell(f"mkdir -p {DATA}/files/downloads && cp {shlex.quote(cp_media)} {local_media} && "
              f"chown {owner}:{owner} {local_media} && chmod 600 {local_media} && restorecon {local_media}")
        payload["items"].append({
            **payload["items"][-1], "id": "completed-navigation-fixture", "status": "Completed",
            "fileName": "navigation-ui-fixture.mkv", "localFileUri": f"file://{local_media}",
            "episodeTitle": "Completed navigation fixture", "cinemanaVariantKey": "fixture-480p",
        })
    stored.text = json.dumps(payload)
    display = downloads.find("./string[@name='cn_download_presentation_1']")
    if display is None:
        display = ET.SubElement(downloads, "string", {"name": "cn_download_presentation_1"})
    display.text = json.dumps({"groupColumns": 3, "showEpisode": not reliability})
    write_private_text(directory, downloads_path, ET.tostring(downloads, encoding="unicode"))
    addons = ET.fromstring(original[addons_path])
    installed = addons.find("./string[@name='installed_manifest_urls_1']")
    if installed is None:
        installed = ET.SubElement(addons, "string", {"name": "installed_manifest_urls_1"})
    installed.text = f"http://127.0.0.1:{port}/download-fixture/manifest.json"
    provisioned = addons.find("./boolean[@name='cinemana_provisioned_1']")
    if provisioned is None:
        provisioned = ET.SubElement(addons, "boolean", {"name": "cinemana_provisioned_1"})
    provisioned.set("value", "true")
    write_private_text(directory, addons_path, ET.tostring(addons, encoding="unicode"))
    batch_path = f"{DATA}/files/cn-batches/1.json"
    write_private_json(directory, batch_path, {
        "id": "legacy-ui-failure-fixture", "profile": 1, "metaId": DOWNLOAD_WORK_ID,
        "type": "series", "title": "Failure history UI fixture",
        "poster": None, "background": None, "logo": None,
        "requests": [
            {"id": DOWNLOAD_EPISODE_ID, "season": 2, "episode": 3, "title": "Requested episode",
             "thumbnail": None, "height": 240, "exact": True, "outcome": "Unavailable"},
            {"id": "alwan.cinemana:898997", "season": 1, "episode": 1, "title": "First season",
             "thumbnail": None, "height": 240, "exact": True, "outcome": "Unavailable"},
        ],
    })
    failure_history = ("Download failures", "سجل التنزيلات المتعذّرة")
    finished_library = ("Select downloads to delete", "تحديد التنزيلات للحذف")
    try:
        launch()
        tap_node("Library", "المكتبة")
        wait_for("paused item and Library toolbar loaded",
                 lambda: DOWNLOAD_WORK in (visible := labels()) and visible & set(finished_library), seconds=25)
        if reliability:
            assert "S2 E3" in labels(), "Hiding additional details also hid the season and episode number"
        tap_node(DOWNLOAD_WORK)
        last_labels = set()

        def stays_on_downloads():
            nonlocal last_labels
            last_labels = labels()
            return DOWNLOAD_WORK in last_labels and bool(last_labels & set(finished_library))

        try:
            wait_for("paused item stays in Library after the status toast", stays_on_downloads, seconds=20)
        except AssertionError:
            print(f"Last paused-item UI labels: {sorted(last_labels)}", flush=True)
            raise
        print("Tapping a paused item stayed in the Library Downloads list", flush=True)
        tap_node(*failure_history)
        wait_for("persisted batch failure records", lambda: len(failed_episodes()) == 2, seconds=25)
        tap_node("Download actions", "خيارات العنصر")
        tap_node("Delete", "حذف")
        wait_for("one failure removed, one left", lambda: len(failed_episodes()) == 1, seconds=20)
        tap_node("Clear failure history", "مسح سجل التعذّر")
        wait_for("failure history closes and its icon disappears", lambda: (
            (visible := labels()) & set(finished_library) and not visible & set(failure_history)
        ), seconds=20)
        print("Paused card stayed in Downloads; legacy failures showed reasons and supported individual and bulk clearing", flush=True)

        tap_node("Groups", "المجموعات")
        wait_for("three-column groups page", lambda: DOWNLOAD_WORK in (visible := labels())
                 and visible & {"Create group", "إنشاء مجموعة"}, seconds=25)
        assert not labels() & {"Group actions", "خيارات المجموعة"}, "Compact groups kept the inline menu button"
        long_press_fixture()
        wait_for("long press opens compact group actions", lambda: labels() & {"Remove group only", "حذف المجموعة فقط"}, seconds=20)
        shell("input keyevent KEYCODE_BACK")
        tap_node("Items", "العناصر")
        print("Three-column groups hid inline actions and retained the long-press menu", flush=True)

        long_press_fixture()
        tap_node("View title details", "عرض تفاصيل العمل")
        wait_for("opened title with season 2 episode 3 selected", lambda: any(
            re.search(r"(?:Play|تشغيل).*S0?2\s*E0?3", label) for label in labels()
        ), seconds=40)
        print("Explicit download details selected the fixture's season 2 episode 3 over its season 1 default", flush=True)
        if reliability:
            tap_detail_control("Download actions", "خيارات العنصر", toward_episodes=True)
            tap_node("Show in Downloads", "عرض في التنزيلات")
            wait_for("show the existing episode inside Downloads", lambda: (
                "Completed navigation fixture" in (visible := labels()) and bool(set(finished_library) & visible)
            ), seconds=25)
            shell("input keyevent KEYCODE_BACK")
            wait_for("return to the original work's details", lambda: (
                bool(labels() & {"Offline download details", "Download episodes", "تنزيل الحلقات"})
            ), seconds=25)
            print("Show in Downloads located the completed episode and returned to the same details screen", flush=True)
            tap_detail_control("Download episodes", "تنزيل الحلقات", toward_episodes=False)
            tap_node("Select shown", "تحديد المعروضة")
            tap_node("Calculate size", "احتساب الحجم")
            wait_for("separate size calculation dialog", lambda: any(
                "Checking size:" in label or "جارٍ فحص الحجم" in label or "could not be determined" in label
                or "تعذّر معرفة" in label or "Video size:" in label or "حجم الفيديو:" in label for label in labels()
            ), seconds=15)
            tap_node("Close", "إغلاق")
            wait_for("closing the calculator preserves the episode selection", lambda: (
                labels() & {"Deselect shown", "إلغاء تحديد المعروضة"}
            ), seconds=15)
            tap_node("Close", "إغلاق")
            wait_for("episode sheet has closed before leaving the title", lambda: (
                (visible := labels()) & {"Offline download details", "Download episodes", "تنزيل الحلقات"}
                and not visible & {"Close", "إغلاق", "Deselect shown", "إلغاء تحديد المعروضة", "Calculate size", "احتساب الحجم"}
            ), seconds=20)
            print("The standalone size calculator could be closed without clearing the selected episodes", flush=True)
        shell("input keyevent KEYCODE_BACK")
        wait_for("back returns to the Library Downloads list", lambda: set(finished_library) & labels(), seconds=25)
    finally:
        force_stop()
        for path, data in original.items():
            write_private_text(directory, path, data)


def verify_active_download_removal(directory, server):
    port = server.server_address[1]
    gate = "/ordered/delete-active-fixture.mp4"
    stalled, release = threading.Event(), threading.Event()
    server.ordered_video_gates[gate] = (stalled, release)
    record = seed_task(directory, port, file_name="delete-active-fixture.mp4", job_id=8341)
    transfer = json.loads(shell(f"cat {record}"))
    item = transfer["item"]
    item.update(
        id="delete-active-fixture", title="000 Active deletion fixture",
        parentMetaId="alwan.cinemana:899010", videoId="alwan.cinemana:899011",
        cinemanaVariantKey="delete-fixture-240p", sourceSubtitles=[],
        sourceUrl=f"http://127.0.0.1:{port}{gate}",
    )
    write_private_json(directory, record, transfer)
    prefs = f"{DATA}/shared_prefs/nuvio_downloads.xml"
    original = shell(f"cat {prefs}")
    tree = ET.fromstring(original)
    stored = tree.find("./string[@name='downloads_payload_1']")
    assert stored is not None
    payload = json.loads(stored.text)
    payload["items"].append(item)
    stored.text = json.dumps(payload)
    write_private_text(directory, prefs, ET.tostring(tree, encoding="unicode"))
    token = hashlib.sha256(b"cn-download-identity-v1")
    for part in (b"cinemana", item["parentMetaId"].encode(), item["videoId"].encode(), b"profile:1:delete-fixture-240p"):
        token.update(struct.pack(">Q", len(part)))
        token.update(part)
    work = f"{SHARED}/work/{token.hexdigest()}"
    journal = f"{RECOVERY}/{token.hexdigest()}.json"
    try:
        launch()
        assert stalled.wait(timeout=40), "The active transfer did not reach the local fixture"
        wait_for("the active staging file exists", lambda: shell(
            f"find {work} -name '*.part' -size +0c 2>/dev/null | head -n 1 || true"
        ), seconds=15)
        tap_node("Library", "المكتبة")
        tap_node("Select downloads to delete", "تحديد التنزيلات للحذف")
        tap_node(item["title"])
        tap_node("Delete (1)", "حذف (1)")
        tap_node("Yes", "نعم")
        wait_for("selected active transfer and recovery files removed",
                 lambda: shell(f"test ! -e {record} && test ! -e {work} && test ! -e {journal} && echo deleted || true"),
                 seconds=35)
        assert "delete-active-fixture" not in shell(f"cat {prefs}")
        assert shell(f"test -s {shlex.quote(SHARED + '/CP fixture/Season 1/Episode 1.mkv')} && echo kept") == "kept"
        print("Deleted an active video, its partial files and recovery record while preserving the unrelated CP episode", flush=True)
    finally:
        release.set()


def test_player_fixture_playback(
    engine="ExoPlayer", verify_subtitles=False, online=False, verify_ass_font=False, verify_ass_markup=False,
    verify_exact_seek=False,
):
    require_fixture_root()
    assert shell(f"pm clear --user 0 {PACKAGE}") == "Success"
    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS")
    shell("svc power stayon true")
    shell("input keyevent KEYCODE_WAKEUP")
    shell("wm dismiss-keyguard")
    shell("settings put secure immersive_mode_confirmations confirmed")
    with ExitStack() as cleanup:
        directory = pathlib.Path(cleanup.enter_context(tempfile.TemporaryDirectory(prefix="cn-player-")))
        output = directory / "cp-playback.mkv"
        # Probe the player on a headless Android image without depending on audio output.
        # The CP archive contains 46 seconds of saved progress.
        srt = directory / "check.srt"
        start = "00" if online else "45"
        srt.write_text(f"1\n00:00:{start},000 --> 00:01:29,000\nSample SRT dialogue\n", encoding="utf-8")
        ass = directory / "check.ass"
        ass.write_text(
            "[Script Info]\nScriptType: v4.00+\nPlayResX: 640\nPlayResY: 360\n"
            "[V4+ Styles]\n"
            "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, "
            "Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, "
            "Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
             "Style: Default,DejaVu Serif,24,&H00FFFFFF,&H00FFFFFF,&H00000000,&H00000000,"
            "0,0,0,0,100,100,0,0,1,2,0,2,20,20,20,1\n"
             "Style: Opening Romaji,DejaVu Serif,24,&H00FFFFFF,&H00FFFFFF,&H00000000,&H00000000,"
            "0,0,0,0,100,100,0,0,1,2,0,2,20,20,20,1\n"
            "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
             f"Dialogue: 0,0:00:{start}.00,0:01:29.00,Default,,0,0,0,,{PLAYER_FIXTURE_ASS_LINE}\n"
             f"Dialogue: 1,0:00:{start}.00,0:01:29.00,Default,,0,0,0,,{{\\bord0}}{PLAYER_FIXTURE_ASS_LINE}\n"
            f"Dialogue: 1,0:00:{start}.00,0:01:29.00,Default,,0,0,0,,{{\\an7\\pos(32,28)}}Sample positioned sign\n"
            f"Dialogue: 0,0:00:{start}.00,0:01:29.00,Default,,0,0,0,,{{\\p1}}m 3 2 b 1 2 3 4 5 6\n"
            f"Dialogue: 0,0:00:{start}.00,0:01:29.00,Opening Romaji,,0,0,0,,{{\\pos(40,40)}}Fragment\n",
            encoding="utf-8",
        )
        malformed_ass = None
        if verify_ass_markup and not verify_ass_font:
            header = ass.read_text(encoding="utf-8").split("Dialogue:", 1)[0]
            dialogue = r"{\c&Hffffff&}اختبار النص العربي\Nالسطر التالي"
            sign = r"{\an7\pos(32,28)}Sample positioned sign"
            start = header + f"Dialogue: 1,0:00:50.00,0:01:29.00,Default,,0,0,0,,{sign}\n"
            text_event = "Dialogue: 0,0:00:50.00,0:01:29.00,Default,,0,0,0,,"
            ass.write_text(start + text_event + dialogue + "\n", encoding="utf-8")
            malformed_ass = directory / "malformed.ass"
            witness = r"Dialogue: 1,0:00:50.00,0:01:29.00,Default,,0,0,0,,{\an9\pos(620,28)}DIRTY" + "\n"
            malformed_ass.write_text(start + witness + text_event + r'{\c&Hffffff&}</font>'
                                     + dialogue + '<FONT face="A > B"></FONT><font/>\n', encoding="utf-8")
        def make_clip(path, size):
            # Give Media3 an audio clock in the headless Android container.
            audio = ["-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo",
                     "-map", f"{4 if malformed_ass else 3}:a", "-c:a", "aac"]
            video_codec = (
                ["-c:v", "libvpx", "-deadline", "realtime", "-cpu-used", "8", "-lag-in-frames", "0"]
                if engine == "ExoPlayer" and verify_exact_seek
                else ["-c:v", "libx264", "-preset", "ultrafast"]
            )
            malformed_input = ["-i", str(malformed_ass)] if malformed_ass else []
            malformed_map = [
                "-map", "3:s", "-metadata:s:s:2", "title=Malformed ASS", "-metadata:s:s:2", "language=spa",
            ] if malformed_ass else []
            video = (
                f"nullsrc=s={size}:r=12,geq=lum='24+10*mod(floor(T),18)':cb=128:cr=128"
                if verify_exact_seek else f"color=s={size}:r=12"
            )
            run("ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", video,
                "-i", str(srt), "-i", str(ass), *malformed_input, *(audio if engine == "ExoPlayer" else []),
                 "-map", "0:v", "-map", "1:s", "-map", "2:s", *malformed_map,
                 "-t", "90", *video_codec, "-threads", "2",
                 "-g", "240" if verify_exact_seek else "12", "-pix_fmt", "yuv420p", "-c:s", "copy",
                 "-metadata:s:s:0", "title=Sample SRT", "-metadata:s:s:0", "language=eng",
                 "-metadata:s:s:1", "title=Sample ASS", "-metadata:s:s:1", "language=ara",
                 "-attach", "/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf",
                 "-metadata:s:t", "mimetype=application/x-truetype-font", str(path))
        make_clip(output, "426x240")
        if malformed_ass:
            embedded = run("ffmpeg", "-v", "error", "-i", str(output), "-map", "0:s:2", "-c:s", "copy", "-f", "ass", "-")
            assert "</font>" in embedded and "<font/>" in embedded
            print("The raw embedded ASS track retains both malformed font tags", flush=True)
        seed_local_profile(directory)
        if verify_ass_font:
            from fontTools.ttLib import TTFont

            font_file = directory / "fixture-font.ttf"
            with TTFont("/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf") as face:
                names = {
                    1: "CN Fixture Mono", 4: "CN Fixture Mono Regular",
                    6: "CNFixtureMono-Regular", 16: "CN Unregistered Typographic Family",
                }
                # TrueType advertises different names for its family and exact face, as STC Bold does.
                for record in list(face["name"].names):
                    if record.nameID in names:
                        face["name"].setName(names[record.nameID], record.nameID, record.platformID,
                                             record.platEncID, record.langID)
                face["name"].setName(names[16], 16, 3, 1, 0x0409)
                face.save(font_file)
            font_dir = f"{DATA}/files/subtitle-fonts"
            write_private_json(directory, f"{font_dir}/fonts.json", [
                {"id": PLAYER_FIXTURE_FONT_ID, "name": "CI imported mono"},
            ])
            adb("push", str(font_file), "/data/local/tmp/cn-fixture-font.ttf")
            owner = shell(f"stat -c %u {DATA}")
            font = f"{font_dir}/{PLAYER_FIXTURE_FONT_ID}"
            shell(f"cp /data/local/tmp/cn-fixture-font.ttf {font} && chown {owner}:{owner} {font} && "
                  f"chmod 600 {font} && restorecon {font}")
            if not online:
                documents = "/sdcard/00 CN subtitle fixtures"
                shell(f"mkdir -p {shlex.quote(documents)}")
                body = ass.read_text(encoding="utf-8")
                if verify_ass_markup:
                    body = body.replace(PLAYER_FIXTURE_ASS_LINE, f"</font>{PLAYER_FIXTURE_ASS_LINE}<font/>")
                for filename, marker in (
                    ("S01E01.ass", "Folder first episode marker"),
                    ("S02E03.ass", "Folder next episode marker"),
                    ("CN manual ASS.ssa", "Manual import marker"),
                ):
                    sidecar = directory / filename
                    sidecar.write_bytes(body.replace("Sample positioned sign", marker).encode("utf-16"))
                    adb("push", str(sidecar), f"{documents}/{filename}")
        write_private_text(
            directory, f"{DATA}/shared_prefs/nuvio_player_settings.xml",
            f'<map><string name="android_playback_engine_1">{engine}</string>'
            '<boolean name="android_libmpv_hardware_decoding_enabled_1" value="false" />'
            '<boolean name="auto_switch_playback_engine_on_error_1" value="false" />'
            '<boolean name="pause_overlay_enabled_1" value="false" />'
            f'<string name="cn_playback_settings_1">{{"cinemanaPlayerLayout":{str(verify_subtitles).lower()},'
            f'"subtitlePanelWidthPercent":70,"autoQuality":false,"seekSeconds":{5 if verify_exact_seek else 15},'
            f'"overrideAssDialogueStyle":{str(verify_ass_font).lower()}}}</string></map>',
        )
        if online:
            server = cleanup.enter_context(http.server.ThreadingHTTPServer(("127.0.0.1", 0), MediaFixture))
            server.media = output.read_bytes()
            server.ass = (malformed_ass or ass).read_text(encoding="utf-8").replace(
                "Sample positioned sign", "HTTP sidecar marker",
            ).encode("utf-16")
            port = server.server_port
            threading.Thread(target=server.serve_forever, daemon=True).start()
            cleanup.callback(server.shutdown)
            adb("reverse", f"tcp:{port}", f"tcp:{port}")
            write_private_text(
                directory, f"{DATA}/shared_prefs/nuvio_addons.xml",
                f'<map><string name="installed_manifest_urls_1">http://127.0.0.1:{port}/player-fixture/manifest.json</string>'
                '<boolean name="cinemana_provisioned_1" value="true" /></map>',
            )
        variants = None
        if verify_subtitles and not online and not verify_exact_seek:
            following = directory / "following.mkv"
            make_clip(following, "1920x1080")
            variants = [(1, 1, "240p", output), (2, 3, "1080p", following), (None, None, "240p", output)]
        resume_ms = 0 if verify_exact_seek and engine == "ExoPlayer" else 46000
        write_cp_fixture(directory, output, SHARED, player_variants=variants, position_ms=resume_ms)
        shell(f"cmd appops set --uid {PACKAGE} MANAGE_EXTERNAL_STORAGE allow")
        launch()
        tap_node("Library", "المكتبة")
        tap_node("Groups", "المجموعات")
        tap_node("CP fixture")
        if verify_exact_seek and engine == "Libmpv":
            artwork = f"{SHARED}/work/data/cn_artwork"
            cover = wait_for("an existing download gains a portable cover", lambda: shell(
                f"find {artwork} -maxdepth 1 -name 'frame-*.jpg' -size +0c 2>/dev/null | head -n 1",
            ).strip(), seconds=35)
            print(f"Verified the existing download has a shared JPEG cover ({pathlib.PurePosixPath(cover).name})", flush=True)
        tap_node("Download actions", "خيارات العنصر")
        tap_node("Play", "تشغيل")

        library_controls = {"Library", "المكتبة", "Select downloads to delete", "تحديد التنزيلات للحذف"}
        player_controls = {"Subtitles", "الترجمات", "Audio tracks", "المسارات الصوتية", "Pause", "إيقاف مؤقت"}
        last_ui = ()

        def playback_position():
            session = re.search(rf"package={re.escape(PACKAGE)}\n(?:[^\n]*\n){{0,12}}?"
                                r"\s*state=PlaybackState \{state=(?:PLAYING\(3\)|3), position=(\d+)",
                                shell("dumpsys media_session"))
            return int(session.group(1)) if session else None

        def player_without_library_bar():
            nonlocal last_ui
            tree = hierarchy()
            nodes = [n for n in tree.iter("node") if n.get("package") == PACKAGE]
            visible = {label for n in nodes
                       for label in (n.get("text"), n.get("content-desc")) if label}
            last_ui = (tree.get("rotation"), sorted(visible))
            if library_controls & visible:
                return False
            if player_controls & visible or tree.get("rotation") in {"1", "3"}:
                position = playback_position()
                return None if position is None else (position,)
            return None

        try:
            (position,) = wait_for("player opens with transport controls", player_without_library_bar, seconds=30)
            wait_for("fixture playback position advances", lambda: (playback_position() or 0) > position, seconds=12)
            if verify_exact_seek:
                wait_for("playback advances far enough to rewind", lambda: (playback_position() or 0) >= 6500, seconds=15)
        except AssertionError:
            print(f"Last player UI: {last_ui}", flush=True)
            print(shell("dumpsys media_session"), flush=True)
            print(adb("logcat", "-d", "-s", "NuvioPlayer", "NuvioPlayerDiag", "NuvioExoPerf", "ExoPlayerImplInternal",
                      "MediaCodec", "CCodec", "AudioTrack", "Mpv"), flush=True)
            raise
        print(f"{engine} played the local SRT/ASS fixture from {resume_ms} ms", flush=True)
        if verify_subtitles or verify_ass_markup or verify_exact_seek:
            verify_player_subtitle_refresh(
                check_download_navigation=not online, switch_to_online=online,
                verify_ass_font=verify_ass_font, verify_ass_markup=malformed_ass is not None, engine=engine,
                verify_exact_seek=verify_exact_seek,
            )
            if not online and not verify_ass_markup and not verify_exact_seek:
                shell("input keyevent KEYCODE_BACK")  # Player
                open_downloads()
                tap_node("Items", "العناصر")
                tap_node("CP film fixture")
                wait_for("the downloaded film starts playing", lambda: (
                    "description=CP film fixture" in shell("dumpsys media_session")
                    and playback_position() is not None
                ), seconds=30)
                verify_player_subtitle_refresh()
                print("Verified the downloaded film's ASS/SRT preview", flush=True)
            return
        shell("input keyevent KEYCODE_BACK")
        wait_for("Back restores the CP group and Library toolbar", lambda: (
            {"CP fixture"} <= (visible := {n.get("text") or n.get("content-desc")
                                           for n in hierarchy().iter("node")})
            and bool(visible & library_controls)
        ), seconds=25)
        print("Local CP playback hid Library navigation and Back restored the download group", flush=True)


def verify_player_subtitle_refresh(
    check_download_navigation=False, switch_to_online=False, verify_ass_font=False,
    verify_ass_markup=False, engine="Libmpv", verify_exact_seek=False,
):
    def controls():
        return {n.get(attr) for n in hierarchy().iter("node") if n.get("package") == PACKAGE
                for attr in ("text", "content-desc")}

    def open_control(*names, can_overflow=False):
        more = {"More controls", "عناصر تحكم أكثر"}
        def tap_visible(labels):
            for node in hierarchy().iter("node"):
                if node.get("package") != PACKAGE or not any(node.get(attr) in labels for attr in ("text", "content-desc")):
                    continue
                coords = [int(value) for value in re.findall(r"\d+", node.get("bounds", ""))]
                if len(coords) != 4:
                    continue
                left, top, right, bottom = coords
                if right > left and bottom > top:
                    shell(f"input touchscreen tap {(left + right) // 2} {(top + bottom) // 2}")
                    return True
            return False

        if tap_visible(names):
            return
        if can_overflow and tap_visible(more):
            tap_node(*names, seconds=10)
            return

        # The image header gives the current orientation when the bare video
        # surface has no accessible nodes and wm size reports portrait dimensions.
        png = subprocess.check_output(["adb", "-s", "127.0.0.1:5555", "exec-out", "screencap", "-p"], timeout=10)
        width, height = struct.unpack(">II", png[16:24])
        for x, y in ((0.25, 0.40), (0.62, 0.24), (0.50, 0.30)):
            shell(f"input touchscreen tap {int(width * x)} {int(height * y)}")
            if tap_visible(names):
                return
            if can_overflow and tap_visible(more):
                tap_node(*names, seconds=10)
                return
        tap_node(*names, seconds=10)

    def pause_playback():
        # The headless image routes media keys to the system Telecom session.
        open_control("Pause", "إيقاف مؤقت")
        wait_for("CN media session pauses", lambda: re.search(
            rf"package={re.escape(PACKAGE)}\n(?:[^\n]*\n){{0,12}}?"
            r"\s*state=PlaybackState \{state=(?:PAUSED\(2\)|2),", shell("dumpsys media_session"),
        ), seconds=8)

    def select_fixture_track(index, *labels):
        def entry():
            nodes = [n for n in hierarchy().iter("node") if n.get("package") == PACKAGE]
            named = next((n for n in nodes if n.get("text") in labels), None)
            # Both tracks are still selectable if an engine omits their container labels.
            unknown = [n for n in nodes if n.get("text") in {"Unknown", "غير معروف"}]
            node = named if named is not None else (unknown[index] if 0 <= index < len(unknown) == 2 else None)
            if node is None:
                return None
            return tuple(map(int, re.findall(r"\d+", node.get("bounds", ""))))

        left, top, right, bottom = wait_for(f"fixture track {labels[0]}", entry, seconds=12)
        shell(f"input touchscreen tap {(left + right) // 2} {(top + bottom) // 2}")

    def capture_player_screen():
        image = subprocess.check_output(
            ["adb", "-s", "127.0.0.1:5555", "exec-out", "screencap", "-p"], timeout=10,
        )
        width, height = struct.unpack(">II", image[16:24])
        return image, width, height

    def subtitle_glyph_pixels(filename, full_width=False):
        image, width, height = capture_player_screen()
        diagnostics = pathlib.Path("cn-player-diagnostics")
        diagnostics.mkdir(exist_ok=True)
        (diagnostics / filename).write_bytes(image)
        dialogue = (0, 50, 100, 50) if full_width else (15, 55, 70, 40)
        regions = (dialogue, (0, 0, 44, 22))
        if full_width:
            regions += ((73, 0, 27, 22),)
        masks = []
        for x, y, w, h in regions:
            crop = f"crop={width*w//100}:{height*h//100}:{width*x//100}:{height*y//100},format=gray"
            pixels = subprocess.run(
                ["ffmpeg", "-v", "error", "-i", "pipe:0", "-vf", crop, "-f", "rawvideo", "pipe:1"],
                input=image, capture_output=True, check=True, timeout=10,
            ).stdout
            masks.append(bytes(pixel > 150 for pixel in pixels))
        return masks

    def dismiss_quick_subtitles(*panel_labels):
        _, width, height = capture_player_screen()
        def dismissed():
            if not set(panel_labels) & controls():
                return True
            shell(f"input touchscreen tap {width // 10} {height // 3}")
            return False
        wait_for("quick subtitle settings closes", dismissed, seconds=12)

    quick = ("SRT · Quick subtitles", "SRT · إعدادات الترجمة السريعة")
    subtitles = ("Subtitles", "الترجمات")
    play = ("Play", "تشغيل")
    preview = ("Subtitle preview", "معاينة الترجمة")

    def select_video_track(index, *labels):
        open_control(*quick)
        tap_node(*subtitles)
        select_fixture_track(index, *labels)
        dismiss_quick_subtitles(*subtitles)

    def hide_transport():
        _, width, height = capture_player_screen()
        def hidden():
            if not set(play) & controls():
                return True
            shell(f"input touchscreen tap {width // 8} {height // 3}")
            return False
        wait_for("transport controls are hidden before comparing subtitle glyphs", hidden, seconds=10)

    def verify_native_ass_markup():
        def position():
            match = re.search(r"state=PlaybackState \{state=(?:PAUSED\(2\)|PLAYING\(3\)), position=(\d+)",
                              shell("dumpsys media_session"))
            return int(match.group(1)) if match else None

        def render_after_cue_starts(filename):
            for _ in range(6):
                current = wait_for("playback position", position, seconds=5)
                if 31_000 <= current < 49_000:
                    break
                if current >= 49_000:
                    open_control("Back 15 seconds", "رجوع 15 ثانية")
                else:
                    open_control("Forward 15 seconds", "تقديم 15 ثانية")
                wait_for("the player reaches the requested seek position", lambda: abs((position() or 0) - current) > 8000, seconds=8)
            else:
                raise AssertionError("Unable to seek to before the ASS fixture cue")
            open_control(*play)
            wait_for("the decoder plays into the ASS cue", lambda: (position() or 0) >= 51_000, seconds=25)
            pause_playback()
            hide_transport()
            paused = position()
            assert paused is not None and 51_000 <= paused < 88_000, (filename, paused)
            print(f"Comparing native ASS at {paused} ms: {filename}", flush=True)
            return subtitle_glyph_pixels(filename, full_width=True)

        def matches(reference, rendered):
            total = sum(reference)
            difference = sum(a != b for a, b in zip(reference, rendered))
            print(f"ASS mask comparison: {total} reference pixels, {difference} changed", flush=True)
            return total > 100 and difference <= max(8, total // 500)

        select_video_track(1, "Sample ASS", "Arabic", "العربية")
        reference, reference_sign, reference_marker = render_after_cue_starts("ass-clean-reference.png")
        select_video_track(2, "Malformed ASS", "Spanish", "الإسبانية", "Unknown", "غير معروف")
        cleaned, cleaned_sign, dirty_marker = render_after_cue_starts("ass-stray-markup.png")
        assert sum(reference_marker) < 25 and sum(dirty_marker) > 100, "the native renderer did not switch to the malformed track"
        assert matches(reference, cleaned), "literal HTML leaked into the ASS dialogue over video"
        assert matches(reference_sign, cleaned_sign), "the positioned ASS sign changed"
        print(f"Verified {engine} renders native ASS with stray font markup identically to the clean cue", flush=True)
        if switch_to_online:
            select_video_track(-1, "Arabic (Player fixture provider)", "العربية (Player fixture provider)")
            sidecar, _, sidecar_marker = render_after_cue_starts("ass-http-stray-markup.png")
            assert sum(sidecar_marker) > 100, "the external ASS test cue did not render"
            assert matches(reference, sidecar), "literal HTML leaked into an external ASS subtitle over video"
            print("Verified the same native cleanup on the extensionless UTF-16 HTTP sidecar", flush=True)

    def verify_native_ass_font():
        def paused_position():
            match = re.search(r"state=PAUSED\(2\), position=(\d+)", shell("dumpsys media_session"))
            return int(match.group(1)) if match else None

        select_video_track(1, "Sample ASS", "Arabic", "العربية")
        if not switch_to_online:
            open_control("Back 15 seconds", "رجوع 15 ثانية")
        open_control(*play)
        def cue_playing():
            position = re.search(r"state=PLAYING\(3\), position=(\d+)", shell("dumpsys media_session"))
            return position and (1_000 if switch_to_online else 46_000) <= int(position.group(1)) < 88_000
        wait_for("playback advances into the ASS cue", cue_playing, seconds=25)
        pause_playback()
        hide_transport()
        before_position = paused_position()
        assert before_position is not None
        before_dialogue, before_sign = subtitle_glyph_pixels("ass-before-font.png")
        open_control(*quick)
        _, width, height = capture_player_screen()
        default_labels = {"Default", "الافتراضي"}
        for _ in range(5):
            if default_labels & controls():
                break
            x = width * 77 // 100
            shell(f"input swipe {x} {height * 80 // 100} {x} {height * 34 // 100} 380")
        tap_node(*default_labels, seconds=10)
        for _ in range(3):
            if "CI imported mono" in controls():
                break
            shell(f"input swipe {width // 2} {height * 67 // 100} {width // 2} {height * 31 // 100} 350")
        tap_node("CI imported mono", seconds=10)
        tap_node("Done", "تم")
        dismiss_quick_subtitles("CI imported mono")
        if engine == "Libmpv":
            native_dir = f"{DATA}/files/subtitle-fonts/.mpv-{PLAYER_FIXTURE_FONT_ID}/font.ttf"
            wait_for("libmpv receives the imported font file", lambda: shell(f"test -s {native_dir} && echo ready") == "ready")
        hide_transport()

        def changed_glyphs():
            after_dialogue, after_sign = subtitle_glyph_pixels("ass-after-font.png")
            difference = sum(a != b for a, b in zip(before_dialogue, after_dialogue))
            sign_difference = sum(a != b for a, b in zip(before_sign, after_sign))
            print(f"ASS glyph pixels before={sum(before_dialogue)}, after={sum(after_dialogue)}, "
                  f"changed={difference}; positioned sign before={sum(before_sign)}, "
                  f"changed={sign_difference}", flush=True)
            # A few antialiased edge pixels can cross the luminance threshold between frames.
            if (min(sum(before_dialogue), sum(after_dialogue), sum(before_sign)) > 50
                    and difference > 50 and sign_difference <= max(8, sum(before_sign) // 500)):
                return after_dialogue

        imported_dialogue = wait_for(
            "native ASS dialogue redraws in the imported font while paused", changed_glyphs, seconds=10,
        )
        after_position = paused_position()
        assert after_position is not None and abs(before_position - after_position) <= 100, (
            before_position, after_position,
        )
        print(f"Verified imported font changes native {engine} ASS dialogue while paused and preserves the sign and time", flush=True)
        return imported_dialogue

    def verify_sidecar_dialogue(marker, filename, expected, seek=False):
        open_control(*preview, can_overflow=True)
        wait_for(f"the active transcript contains {marker}", lambda: marker in controls(), seconds=15)
        if seek:
            tap_node(PLAYER_FIXTURE_ASS_LINE, seconds=10)
        shell("input keyevent KEYCODE_BACK")
        if seek:
            open_control(*play)
            wait_for("the local sidecar is painted after seeking into its cue", lambda: (
                re.search(r"state=PLAYING\(3\), position=(4[6-9]\d{3}|[5-8]\d{4})", shell("dumpsys media_session"))
            ), seconds=15)
            pause_playback()
        hide_transport()

        def matches():
            dialogue, _ = subtitle_glyph_pixels(filename)
            return sum(a != b for a, b in zip(dialogue, expected)) <= sum(expected) // 20
        wait_for("the same imported face renders the sidecar", matches, seconds=15)

    def open_fixture_folder_in_picker():
        def picker_controls():
            return {node.get(attr) for node in hierarchy().iter("node")
                    if node.get("package", "").endswith("documentsui")
                    for attr in ("text", "content-desc")}
        picker = wait_for("Android file picker", picker_controls, seconds=12)
        if "CN manual ASS.ssa" in picker:
            return
        if "Show roots" in picker:
            tap_node("Show roots", seconds=8)
            tap_node(shell("getprop ro.product.model"), seconds=8)
        _, width, height = capture_player_screen()
        for _ in range(3):
            if "00 CN subtitle fixtures" in picker_controls():
                break
            shell(f"input swipe {width // 2} {height * 84 // 100} {width // 2} {height * 44 // 100} 400")
        tap_node("00 CN subtitle fixtures", seconds=12)

    def verify_local_ass_imports(expected):
        imported_file = "CN manual ASS.ssa"
        open_control(*quick)
        tap_node("Import subtitle", "استيراد ترجمة", seconds=10)
        shell("wm size 1440x2560")
        try:
            open_fixture_folder_in_picker()
            tap_node(imported_file, seconds=15)
            wait_for("the manual file is imported before restoring screen size", lambda: imported_file in controls(), seconds=15)
        finally:
            shell("wm size reset")
        dismiss_quick_subtitles(*subtitles)
        verify_sidecar_dialogue("Manual import marker", "ass-imported-sidecar.png", expected, seek=True)
        print("Verified the imported font also renders manually imported UTF-16 SSA", flush=True)

        open_control(*quick)
        tap_node("Follow subtitles for this series", "متابعة ترجمات هذا العمل", seconds=10)
        tap_node("Choose subtitle folder", "اختيار مجلد الترجمة", seconds=10)
        # In landscape, the protected-root warning can cover the first grid row.
        shell("wm size 1440x2560")
        try:
            open_fixture_folder_in_picker()
            tap_node("USE THIS FOLDER", "Use this folder", "استخدام هذا المجلد", seconds=15)
            tap_node("ALLOW", "Allow", "سماح", seconds=15)
            wait_for("the selected folder matches this episode", lambda: "S01E01.ass" in controls(), seconds=15)
        finally:
            shell("wm size reset")
        tap_node("Done", "تم", seconds=10)
        dismiss_quick_subtitles(*subtitles)
        select_video_track(-1, "S01E01.ass")
        verify_sidecar_dialogue("Folder first episode marker", "ass-followed-sidecar.png", expected, seek=True)
        open_control("Next Episode", "الحلقة التالية")
        wait_for("downloaded S2 E3 opens with the folder still enabled", lambda: (
            "description=CP fixture, S2 E3" in shell("dumpsys media_session")
        ), seconds=15)
        pause_playback()
        open_control(*preview, can_overflow=True)
        wait_for("folder following attaches the next file automatically", lambda: (
            "Folder next episode marker" in controls()
        ), seconds=15)
        tap_node("Done", "تم", seconds=10)
        print("Verified the imported font in a followed ASS folder and automatic attachment of its next file", flush=True)

    pause_playback()
    def verify_frame_seeks():
        def paused_position():
            match = re.search(r"state=PAUSED\(2\), position=(\d+)", shell("dumpsys media_session"))
            return int(match.group(1)) if match else None

        def displayed_luma():
            image, width, height = capture_player_screen()
            crop = f"crop=32:32:{width//2-16}:{height//3-16},format=gray"
            pixels = subprocess.run(
                ["ffmpeg", "-v", "error", "-i", "pipe:0", "-vf", crop, "-f", "rawvideo", "pipe:1"],
                input=image, capture_output=True, check=True, timeout=10,
            ).stdout
            return sorted(pixels)[len(pixels) // 2]

        for seconds, labels in [(-5, ("Back 5 seconds", "رجوع 5 ثانية")), (5, ("Forward 5 seconds", "تقديم 5 ثانية"))]:
            before = wait_for("paused media position", paused_position, seconds=5)
            hide_transport()
            previous_pixel = displayed_luma()
            open_control(*labels)
            after = wait_for("the paused seek lands at the requested frame", lambda: (
                current if (current := paused_position()) is not None and abs(current - before - seconds * 1000) < 250 else None
            ), seconds=10)
            hide_transport()
            expected = [(8 + 10 * ((after // 1000 + offset) % 18)) * 255 / 219 for offset in (0, 1)]
            def changed_frame():
                pixel = displayed_luma()
                return pixel if abs(pixel - previous_pixel) > 25 and min(abs(pixel - e) for e in expected) < 17 else None
            pixel = wait_for("screen shows the new decoded frame", changed_frame, seconds=12)
            print(f"Verified {seconds:+} s jump: {before} → {after} ms, screen luma {previous_pixel} → {pixel}", flush=True)

    if verify_exact_seek:
        verify_frame_seeks()
        if not switch_to_online:
            return
    if switch_to_online:
        open_control("Episodes", "الحلقات")
        episode_filter = ("Show downloaded episodes only", "إظهار الحلقات المحمّلة فقط")
        tap_node(*episode_filter)
        tap_node("Stream-only fixture episode", seconds=25)
        tap_node("HTTP subtitle fixture", seconds=25)
        wait_for("the stream-only episode is playing", lambda: (
            "description=CP fixture, S1 E2" in (session := shell("dumpsys media_session"))
            and "state=PLAYING(3)" in session
        ), seconds=30)
        if verify_exact_seek:
            wait_for("HTTP playback advances far enough to rewind", lambda: (
                (m := re.search(r"state=PLAYING\(3\), position=(\d+)", shell("dumpsys media_session")))
                and int(m.group(1)) >= 6500
            ), seconds=15)
        pause_playback()
        if verify_exact_seek:
            verify_frame_seeks()
            print(f"Verified {engine} decoded accurate local and HTTP seek frames", flush=True)
            return
        open_control("Episodes", "الحلقات")
        # Re-enable it explicitly for streaming, then return to the ordinary list.
        tap_node(*episode_filter)
        wait_for("the manually enabled episode filter excludes the stream-only episode",
                 lambda: "Stream-only fixture episode" not in controls(), seconds=8)
        tap_node(*episode_filter)
        wait_for("the stream-only episode reappears", lambda: "Stream-only fixture episode" in controls(), seconds=8)
        shell("input keyevent KEYCODE_BACK")
        open_control("Sources", "المصادر", can_overflow=True)
        wait_for("an undownloaded episode offers online qualities", lambda: "HTTP subtitle fixture" in controls(), seconds=12)
        assert not {"Show downloaded qualities only", "إظهار الجودات المحمّلة فقط"} & controls()
        shell("input keyevent KEYCODE_BACK")
        print("Verified streaming and manual episode filtering; online sources stay available for the undownloaded episode", flush=True)
    if verify_ass_markup:
        verify_native_ass_markup()
        return
    if check_download_navigation:
        skip_labels = {"Skip 85 s", "تخطي 85 ث"}
        wait_for("the pinned multi-skip icon is visible", lambda: skip_labels & controls(), seconds=8)
        open_control("More controls", "عناصر تحكم أكثر")
        wait_for("the expanded toolbar hides pinned multi-skip", lambda: (
            {"Fewer controls", "عناصر تحكم أقل"} & controls() and not skip_labels & controls()
        ), seconds=8)
        open_control("Fewer controls", "عناصر تحكم أقل")
        wait_for("closing the toolbar restores pinned multi-skip", lambda: skip_labels & controls(), seconds=8)
        print("Verified multi-skip visibility while the toolbar expands", flush=True)
    imported_dialogue = verify_native_ass_font() if verify_ass_font else None
    if switch_to_online and imported_dialogue is not None:
        select_video_track(-1, "Arabic (Player fixture provider)", "العربية (Player fixture provider)")
        verify_sidecar_dialogue("HTTP sidecar marker", "ass-http-sidecar.png", imported_dialogue)
        print("Verified the imported font also renders an extensionless UTF-16 HTTP ASS sidecar", flush=True)
    elif check_download_navigation and imported_dialogue is not None:
        verify_local_ass_imports(imported_dialogue)
        return
    select_video_track(0, "Sample SRT", "English", "الإنجليزية")
    active_cue = "Sample SRT dialogue"
    open_control("Subtitle preview", "معاينة الترجمة", can_overflow=True)
    wait_for("preview follows the English video track", lambda: active_cue in controls(), seconds=12)
    tap_node("Subtitle preview settings", "إعدادات معاينة الترجمة", seconds=10)
    wait_for("preview width and transparency settings", lambda: (
        {"Preview width", "Preview background transparency"} <= controls()
        or {"عرض المعاينة", "شفافية خلفية المعاينة"} <= controls()
    ), seconds=12)
    shell("input keyevent KEYCODE_BACK")
    tap_node("Subtitles", "الترجمات", seconds=8)
    select_fixture_track(1, "Sample ASS", "Arabic", "العربية")
    def shows_ass():
        labels = [node.get("text", "") for node in hierarchy().iter("node") if node.get("package") == PACKAGE]
        return (
            labels.count(PLAYER_FIXTURE_ASS_LINE) == 1
            and "Sample positioned sign" in labels
            and not any("m 3 2 b" in label or label == "Fragment" for label in labels)
        )

    wait_for("selected ASS dialogue and positioned sign are listed", shows_ass, seconds=12)
    shell("input keyevent KEYCODE_BACK")
    open_control("Subtitle preview", "معاينة الترجمة", can_overflow=True)
    wait_for("reopening retains Arabic ASS while the video track is English", lambda: (
        shows_ass() and {"Unlock preview track", "إلغاء قفل مسار المعاينة"} & controls()
    ), seconds=12)
    tap_node("Unlock preview track", "إلغاء قفل مسار المعاينة", seconds=8)
    wait_for("unlocking Arabic restores the English video track", lambda: active_cue in controls(), seconds=12)
    wait_for("preview returns to following the player track", lambda: {
        "Lock preview track", "قفل مسار المعاينة"
    } & controls(), seconds=12)
    print("Verified preview settings, Arabic ASS locked over English SRT across drawer reopen, and unlock", flush=True)
    if check_download_navigation:
        shell("input keyevent KEYCODE_BACK")
        open_control("Subtitle preview", "معاينة الترجمة", can_overflow=True)
        wait_for("the active-track preview can be reopened", lambda: active_cue in controls(), seconds=12)
        tap_node("Lock preview track", "قفل مسار المعاينة", seconds=8)
        shell("input keyevent KEYCODE_BACK")
        open_control("Next Episode", "الحلقة التالية")
        wait_for("downloaded S2 E3 opens directly", lambda: (
            "description=CP fixture, S2 E3" in shell("dumpsys media_session")
        ), seconds=15)
        pause_playback()
        open_control("Subtitle preview", "معاينة الترجمة", can_overflow=True)
        wait_for("the next episode starts with its preview unlocked", lambda: (
            {"Lock preview track", "قفل مسار المعاينة"} & controls()
        ), seconds=10)
        shell("input keyevent KEYCODE_BACK")
        open_control("Sources", "المصادر", can_overflow=True)
        wait_for("the 1080p local quality is listed for the next episode", lambda: {"1080p"} <= controls(), seconds=12)
        assert "240p" not in controls()
        print("Verified next downloaded episode across seasons (240p → 1080p), its local quality and filter", flush=True)
        shell("input keyevent KEYCODE_BACK")
        open_control("Previous episode", "الحلقة السابقة")
        wait_for("downloaded S1 E1 opens again", lambda: (
            "description=CP fixture, S1 E1" in shell("dumpsys media_session")
        ), seconds=15)
        pause_playback()
        open_control("Sources", "المصادر", can_overflow=True)
        wait_for("the 240p local quality is restored", lambda: {"240p"} <= controls(), seconds=12)
        assert "1080p" not in controls()
        print("Verified previous downloaded episode across seasons (1080p → 240p)", flush=True)
        shell("input keyevent KEYCODE_BACK")
        open_control("Subtitle preview", "معاينة الترجمة", can_overflow=True)
        tap_node(*subtitles)
        select_fixture_track(1, "Sample ASS", "Arabic", "العربية")
        wait_for("episode preview locks before leaving the player", shows_ass, seconds=12)
        tap_node("Done", "تم", seconds=10)
        def restored_group():
            if {"Download actions", "خيارات العنصر"} & controls():
                return True
            shell("input keyevent KEYCODE_BACK")
            return False
        wait_for("leaving the player restores the download group", restored_group, seconds=15)
        tap_node("Download actions", "خيارات العنصر", seconds=15)
        tap_node("Play", "تشغيل")
        wait_for("the same downloaded episode starts again", lambda: (
            "description=CP fixture, S1 E1" in (session := shell("dumpsys media_session"))
            and "state=PLAYING(3)" in session
        ), seconds=30)
        pause_playback()
        select_video_track(0, "Sample SRT", "English", "الإنجليزية")
        open_control("Subtitle preview", "معاينة الترجمة", can_overflow=True)
        wait_for("reentering the same episode clears the preview lock", lambda: (
            {"Lock preview track", "قفل مسار المعاينة"} & (labels := controls()) and active_cue in labels
        ), seconds=12)
        print("Verified the preview unlocks on episode change and after leaving and reentering", flush=True)
        shell("input keyevent KEYCODE_BACK")


def verify_list_appearance(directory, port):
    seed_local_profile(directory)
    prefs = f"{DATA}/shared_prefs"

    def seed_strings(file, values, booleans=()):
        root = ET.Element("map")
        for key, value in values.items():
            ET.SubElement(root, "string", {"name": key}).text = value
        for key in booleans:
            ET.SubElement(root, "boolean", {"name": key, "value": "true"})
        write_private_text(directory, f"{prefs}/{file}.xml", ET.tostring(root, encoding="unicode"))

    def load_setting(file, key):
        stored = shell(f"cat {prefs}/{file}.xml 2>/dev/null || true")
        if not stored:
            return {}
        entry = ET.fromstring(stored).find(f"./string[@name='{key}']")
        return json.loads(entry.text) if entry is not None else {}

    def nodes():
        return [node for node in hierarchy().iter("node") if node.get("package") == PACKAGE]

    def labels():
        return {value for node in nodes() for value in (node.get("text"), node.get("content-desc")) if value}

    def bounds(node):
        return tuple(map(int, re.findall(r"\d+", node.get("bounds", ""))))

    def swipe(x, start, end):
        shell(f"input swipe {x} {start} {x} {end} 450")

    def drag_scrollbar():
        def find_bar():
            return next((bounds(node) for node in nodes()
                         if node.get("class") in {"android.widget.SeekBar", "android.widget.ProgressBar"}
                         and len(bounds(node)) == 4 and bounds(node)[2] - bounds(node)[0] < width // 8
                         and bounds(node)[3] - bounds(node)[1] > height // 4), None)

        left, top, right, bottom = wait_for("the side scrollbar", find_bar, seconds=15)
        swipe((left + right) // 2, top + (bottom - top) // 12, bottom - 2)
        return left, top, right, bottom

    def dismiss_sheet(marker):
        shell("input keyevent KEYCODE_BACK")
        wait_for(f"{marker} closed", lambda: marker not in labels(), seconds=15)

    seed_strings("cn_storage_prompt", {}, booleans=("direct_access_intro_done", "shown"))
    seed_strings("nuvio_addons", {
        "installed_manifest_urls_1": f"http://127.0.0.1:{port}/list-fixture/manifest.json",
    }, booleans=("cinemana_provisioned_1",))
    seed_strings("nuvio_meta_screen_settings", {
        "meta_screen_settings_payload_1": json.dumps({"episodeCardStyle": "list"}),
    })
    downloads = [
        {"id": f"list-download-{i}", "contentType": "series", "parentMetaId": LIST_WORK_ID,
         "parentMetaType": "series", "videoId": f"{LIST_WORK_ID}:{i}", "title": LIST_WORK,
         "episodeTitle": f"List episode {i:02d}", "seasonNumber": 1, "episodeNumber": i,
         "providerName": "List fixture provider", "streamTitle": "Fixture",
         "sourceUrl": f"http://127.0.0.1:{port}/media.mp4",
         "fileName": f"list-fixture-{i}.mp4", "status": "Paused", "createdAtEpochMs": i, "updatedAtEpochMs": i}
        for i in range(1, LIST_EPISODE_COUNT + 1)
    ]
    seed_strings("nuvio_downloads", {"downloads_payload_1": json.dumps({"items": downloads})})
    watch_names = ["Resume Gamma", "Resume Alpha", "Resume Beta"]
    now_ms = int(time.time() * 1000)
    watched = []
    for i, name in enumerate(watch_names):
        media_id = f"test.cn.list:movie-{i}"
        watched.append({
            "contentType": "movie", "parentMetaType": "movie", "parentMetaId": media_id, "videoId": media_id,
            "title": name, "lastPositionMs": 25000, "durationMs": 180000, "lastUpdatedEpochMs": now_ms - i * 1000,
        })
    seed_strings("nuvio_watch_progress", {"watch_progress_payload_1": json.dumps({"entries": watched})})
    adb("reverse", f"tcp:{port}", f"tcp:{port}")
    launch()
    width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm size"))[-1])

    # Use a nonalphabetical progress order and remove the first and last cards.
    tap_node("More", "المزيد")
    wait_for("the vertical Continue Watching page", lambda: (
        labels() & {"Select items to remove", "تحديد أعمال لإزالتها"}
    ), seconds=25)
    def visible_wide_cards():
        tree = hierarchy()
        parents = {child: parent for parent in tree.iter() for child in parent}
        cards = {}
        for node in tree.iter("node"):
            name = node.get("text")
            if name not in watch_names:
                continue
            row = node
            while row in parents and row.get("clickable") != "true":
                row = parents[row]
            cards[name] = bounds(row)
        return cards if len(cards) == 3 else None

    visible = wait_for("all three wide cards", visible_wide_cards, seconds=18)
    assert sorted(visible, key=lambda name: visible[name][1]) == watch_names, visible
    assert all(right - left >= width * 85 // 100 for left, _, right, _ in visible.values()), visible
    tap_node("Select items to remove", "تحديد أعمال لإزالتها")
    tap_node(watch_names[0])
    tap_node(watch_names[2])
    tap_node("Remove (2)", "إزالة (2)")
    wait_for("both selected entries removed", lambda: (
        watch_names[1] in (visible := labels()) and watch_names[0] not in visible and watch_names[2] not in visible
    ), seconds=20)
    wait_for("only the unselected entry persisted", lambda: [
        entry["title"] for entry in load_setting("nuvio_watch_progress", "watch_progress_payload_1").get("entries", [])
    ] == [watch_names[1]], seconds=15)
    shell("input keyevent KEYCODE_BACK")
    print("Continue Watching used the shelf order and removed two selected works while retaining unselected progress", flush=True)

    tap_node("Library", "المكتبة")
    wait_for("episode-level rating of 7.6", lambda: {"List episode 01", "S1 E1", "IMDb", "7.6"} <= labels())
    assert "9.1" not in labels() and LIST_WORK not in labels(), "The card used work metadata with additional details off"
    drag_scrollbar()
    wait_for("dragging the downloads scrollbar jumps to the final episode", lambda: "List episode 20" in labels(), seconds=15)
    tap_node("Download settings", "إعدادات التنزيلات")
    tap_node("Item appearance", "شكل العناصر")
    opacity_labels = {"Scrollbar opacity", "شفافية شريط التمرير"}
    wait_for("defaults for scrollbar opacity", lambda: (
        "20%" in (visible := labels()) and visible & opacity_labels
    ), seconds=15)
    def presentation():
        return load_setting("nuvio_downloads", "cn_download_presentation_1")

    (left, top, right, bottom), slider_label = wait_for("Downloads opacity slider", lambda: next((
        (bounds(node), node.get("content-desc")) for node in nodes() if node.get("content-desc") in opacity_labels
    ), None), seconds=15)
    span = right - left
    rtl = slider_label == "شفافية شريط التمرير"
    start = left + span * (3 if rtl else 1) // 4
    end = left + span * (1 if rtl else 3) // 4
    center_y = (top + bottom) // 2
    shell(f"input swipe {start} {center_y} {end} {center_y} 450")
    try:
        wait_for("higher opacity saved", lambda: 50 < presentation().get("itemScrollbarOpacity", 20) <= 100, seconds=15)
    except AssertionError:
        print(f"Opacity slider bounds: {(left, top, right, bottom)}; saved presentation: {presentation()}", flush=True)
        raise
    for _ in range(3):
        if any(node.get("text") in {"Yellow", "أصفر"} and bounds(node)[3] < height * 9 // 10
               for node in nodes()):
            break
        swipe(width // 2, height * 86 // 100, height * 57 // 100)
    tap_node("Yellow", "أصفر")
    wait_for("yellow choice saved", lambda: presentation().get("episodeRating") == "Yellow", seconds=15)
    dismiss_sheet("Episode IMDb rating")
    force_stop()
    launch()
    tap_node("Library", "المكتبة")
    wait_for("episode rating in yellow mode", lambda: {"List episode 01", "IMDb", "7.6"} <= labels(), seconds=20)
    tap_node("Download settings", "إعدادات التنزيلات")
    tap_node("Item appearance", "شكل العناصر")
    for _ in range(3):
        if labels() & {"Disabled", "معطّل"}:
            break
        swipe(width // 2, height * 86 // 100, height * 57 // 100)
    tap_node("Disabled", "معطّل")
    wait_for("disabled choice saved", lambda: presentation().get("episodeRating") == "Disabled", seconds=15)
    dismiss_sheet("Episode IMDb rating")
    force_stop()
    launch()
    tap_node("Library", "المكتبة")
    wait_for("IMDb remains hidden after relaunch", lambda: (
        "List episode 01" in (visible := labels()) and not visible & {"IMDb", "7.6"}
    ), seconds=20)
    print("Downloads used the episode's rating, hid details by default, supported dragging and saved both rating choices", flush=True)

    tap_node("Download actions", "خيارات العنصر")
    tap_node("View title details", "عرض تفاصيل العمل")
    wait_for("fixture Details loaded", lambda: LIST_WORK in labels(), seconds=30)
    assert load_setting("nuvio_meta_screen_settings", "meta_screen_settings_payload_1").get("episode_scrollbar_opacity") == 20
    for _ in range(8):
        lookup = next((node for node in nodes() if node.get("text") in {"Show all", "عرض الكل"}
                       and height // 6 < (bounds(node)[1] + bounds(node)[3]) // 2 < height * 3 // 4), None)
        if lookup is not None:
            left, top, right, bottom = bounds(lookup)
            shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
            break
        swipe(width // 2, height * 7 // 10, height * 4 // 10)
    else:
        raise AssertionError(f"Episode lookup did not appear: {sorted(labels())}")
    def episode_search_bounds():
        return next((bounds(node) for node in nodes() if node.get("class") == "android.widget.EditText"), None)

    search_bounds = wait_for("the episode lookup search field", episode_search_bounds, seconds=20)
    bar_left, bar_top, _, _ = drag_scrollbar()
    assert bar_left > width * 3 // 4 and bar_top >= search_bounds[3], (bar_left, bar_top, search_bounds)
    wait_for("dragging the episode scrollbar jumps to the final episode", lambda: "List episode 20" in labels(), seconds=15)
    assert episode_search_bounds() == search_bounds, "Episode search moved while scrolling"
    print("Episode search stayed pinned and the scrollbar on the right began under it and reached the final episode", flush=True)


def reset_player_fixture():
    require_fixture_root()
    assert shell(f"pm clear --user 0 {PACKAGE}") == "Success"
    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS")
    with tempfile.TemporaryDirectory(prefix="cn-player-settings-") as storage:
        directory = pathlib.Path(storage)
        seed_local_profile(directory)
        write_private_text(
            directory,
            f"{DATA}/shared_prefs/cn_storage_prompt.xml",
            '<map><boolean name="direct_access_intro_done" value="true" />'
            '<boolean name="shown" value="true" /></map>',
        )


def test_live_cinemana_player():
    # The clean test device ships with the embedded provider only.
    assert not shell("pm path com.termux || true")
    reset_player_fixture()
    launch()
    wait_for("the Home screen with the Cinemana provider provisioned", lambda: (
        "cinemana_provisioned_1" in shell(f"cat {DATA}/shared_prefs/nuvio_addons.xml 2>/dev/null || true")
        and any(
            node.get(attr) in {"Home", "الرئيسية"}
            for node in hierarchy().iter("node") if node.get("package") == PACKAGE
            for attr in ("text", "content-desc")
        )
    ), seconds=40)
    deep_link = shlex.quote("nuvio://meta?type=movie&id=alwan.cinemana%3A101909")
    result = shell(f"am start -W -a android.intent.action.VIEW -d {deep_link} -p {PACKAGE}")
    assert "Status: ok" in result, result
    if any(node.get("text") in {"Retry", "إعادة المحاولة"} for node in hierarchy().iter("node")):
        tap_node("Retry", "إعادة المحاولة", seconds=10)
    tap_node("Play", "تشغيل", seconds=85)
    pid = wait_for("CN after opening the live stream", lambda: shell(f"pidof {PACKAGE}"))
    wait_for("two tracks from the embedded Android subtitle runtime", lambda: (
        "Embedded lookup returned 2 tracks" in adb("logcat", "-d", f"--pid={pid}", "-s", "CinemanaSubtitles")
    ), seconds=32)

    def open_subtitles():
        nodes = list(hierarchy().iter("node"))
        for node in nodes:
            if node.get("content-desc") in ("Subtitles", "الترجمات"):
                left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds", "")))
                shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
                return True
        # Tap the video surface to wake player controls that have faded out.
        app_nodes = [node for node in nodes if node.get("package") == PACKAGE]
        if app_nodes:
            left, top, right, bottom = map(int, re.findall(r"\d+", app_nodes[0].get("bounds", "")))
            shell(f"input tap {left + (right - left) // 3} {top + (bottom - top) // 2}")
        return False

    wait_for("player subtitle controls", open_subtitles, seconds=35)
    for label in ("Arabic", "English"):
        tap_node(label, {"Arabic": "العربية", "English": "الإنجليزية"}[label], seconds=22)
        def visible_srt():
            return len([node for node in hierarchy().iter("node") if node.get("text") == "SRT"]) == 1
        wait_for(f"one SRT track for {label}", visible_srt, seconds=20)
    print("The built-in Cinemana player lists one Arabic SRT and one English SRT without Termux", flush=True)


def test_player_quality_settings():
    reset_player_fixture()

    def enter_stream_settings():
        tap_node("Account", "الحساب")
        size = re.findall(r"(\d+)x(\d+)", shell("wm size"))
        width, height = map(int, size[-1])
        for _ in range(7):
            nodes = hierarchy().iter("node")
            if any(n.get("text") in {"Playback", "التشغيل"} for n in nodes):
                break
            shell(f"input swipe {width // 2} {height * 3 // 4} {width // 2} {height // 3} 380")
        tap_node("Playback", "التشغيل", seconds=18)
        tap_node("Stream selection", "اختيار مصدر البث", seconds=18)

    launch()
    enter_stream_settings()
    wait_for("initial automatic quality of 240", lambda: any(
        ("240" in (node.get("text") or "") or "٢٤٠" in (node.get("text") or ""))
        for node in hierarchy().iter("node")
    ), seconds=22)
    tap_node("Use a fixed preferred quality", "تحديد جودة مفضلة ثابتة")
    tap_node("Preferred resolution", "الدقة المفضلة")
    tap_node("720p", "720", "٧٢٠")
    path = f"{DATA}/shared_prefs/nuvio_player_settings.xml"

    def fixed_quality_saved():
        raw = shell(f"cat {path} 2>/dev/null || true")
        if not raw:
            return False
        element = ET.fromstring(raw).find("./string[@name='cn_playback_settings_1']")
        if element is None:
            return False
        preferences = json.loads(element.text)
        if preferences.get("fixedQuality") is not True or preferences.get("fixedHeight") != 720:
            return False
        expected_defaults = {
            "customizeGestures": True, "volumeGesture": True, "brightnessGesture": False,
            "sideDoubleTap": True, "centerDoubleTap": True, "hideControlsOnDoubleTap": True,
            "seekSeconds": 5, "horizontalSeekSeconds": 60, "seekThumbnails": True, "fastSeek": False,
            "showPrevious": True, "showNext": True, "centerEpisodeButtons": True,
            "previousRewindSeconds": 15, "immediateNext": True, "showAudio": False,
            "showMultiSkip": True, "multiSkipSeconds": 85,
            "pinMultiSkip": True, "cinemanaPlayerLayout": True, "splitCinemanaTime": True,
            "combinedTimeOnLeft": True, "downloadedEpisodesOnly": True, "downloadedQualitiesOnly": True,
            "subtitlePanelTransparency": 30, "unrestrictedSubtitleValues": False,
            "overrideAssDialogueStyle": False,
        }
        for name, expected in expected_defaults.items():
            assert preferences.get(name) == expected, (name, preferences.get(name), expected)
        appearance = preferences["subtitlePreview"]
        assert (appearance["transparency"], appearance["widthPercent"], appearance["background"]) == (60, 70, -16777216)
        return True

    wait_for("720 fixed quality stored for active profile", fixed_quality_saved, seconds=12)
    force_stop()
    launch()
    enter_stream_settings()
    wait_for("720 fixed quality restored after force stop", lambda: any(
        node.get("text") in {"720p", "720", "٧٢٠"} for node in hierarchy().iter("node")
    ), seconds=18)
    print("Cinemana quality started at 240 and persisted fixed 720 across relaunch", flush=True)
    print("Verified the saved defaults for gestures, episode controls and SRT/ASS preferences", flush=True)


def verify_local_account(directory, port):
    profile = {"id": PLAYER_FIXTURE_ID, "type": "series", "title": "CP fixture"}
    old = dict(profile, videoId=PLAYER_FIXTURE_EPISODE_ID, season=1, episode=1)
    state = {
        "accountId": "8b7aa193-f6ec-4eab-8960-07dc02d60716",
        "name": "Fixture",
        "lists": {"Subscriptions": [old]},
        # Only the independent check on opening CN should populate the inbox.
        "settings": {"Notifications": {"checkIntervalMinutes": 0}},
    }
    prefs = ET.Element("map")
    ET.SubElement(prefs, "string", {"name": "state"}).text = json.dumps(state)
    write_private_text(directory, f"{DATA}/shared_prefs/cn_cinemana_account.xml", ET.tostring(prefs, encoding="unicode"))
    write_private_text(
        directory, f"{DATA}/shared_prefs/nuvio_addons.xml",
        f'<map><string name="installed_manifest_urls_1">http://127.0.0.1:{port}/player-fixture/manifest.json</string>'
        '<boolean name="cinemana_provisioned_1" value="true" /></map>',
    )
    adb("reverse", f"tcp:{port}", f"tcp:{port}")
    shell(f"cmd appops set --uid {PACKAGE} MANAGE_EXTERNAL_STORAGE allow")
    launch()
    tap_node("Account", "الحساب")
    tap_node("Local account", "الحساب المحلي")
    # Tap the editable field, not the display name preview.
    for node in hierarchy().iter("node"):
        if node.get("class") == "android.widget.EditText" and node.get("text") == "Fixture":
            left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds", "")))
            shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
            break
    else:
        raise AssertionError("The account name field is not editable")
    shell("input keyevent KEYCODE_MOVE_END")
    shell("input text %sName")
    account_file = f"{DATA}/shared_prefs/cn_cinemana_account.xml"

    def persisted():
        raw = shell(f"cat {account_file}")
        return json.loads(ET.fromstring(raw).find("string").text)

    wait_for("local name saves without a Save action", lambda: persisted().get("name") == "Fixture Name", seconds=20)
    wait_for("the release worker records the new episode in the inbox", lambda: any(
        row.get("videoId") == PLAYER_FIXTURE_STREAM_ONLY_ID
        for row in persisted().get("lists", {}).get("Notifications", [])
    ), seconds=45)
    wait_for("one system release notification", lambda: "cn_local_episode_releases" in shell("dumpsys notification"), seconds=25)
    force_stop()
    launch()
    tap_node("Account", "الحساب")
    wait_for("local name persists on the account tab", lambda: any(
        node.get("text") == "Fixture Name" for node in hierarchy().iter("node")
    ), seconds=20)
    tap_node("Notifications", "الإشعارات")
    tap_node("List settings", "إعدادات القائمة")
    wait_for("the list exposes its sort controls", lambda: any(
        node.get("text") in {"Newest first", "الأحدث أولًا"} for node in hierarchy().iter("node")
    ), seconds=15)
    shell("input keyevent KEYCODE_BACK")  # Dismiss the full-width list settings sheet.
    tap_node("CP fixture")
    wait_for("the notification opens details with the second episode selected", lambda: any(
        re.search(r"S1\s*E2", node.get("text") or "") and ("Play" in (node.get("text") or "") or "تشغيل" in (node.get("text") or ""))
        for node in hierarchy().iter("node")
    ), seconds=30)
    tap_node("Add to favorites", "إضافة إلى المفضلات")
    tap_node("Watch later", "المشاهدة لاحقًا")
    def saved_entries():
        snapshot = persisted()
        lists = snapshot.get("lists", {})
        return snapshot if lists.get("Favorites") and lists.get("Later") else None

    saved = wait_for("separate favorite and Watch later entries", saved_entries, seconds=15)
    assert saved["lists"]["Favorites"][0].get("videoId") is None
    assert saved["lists"]["Later"][0]["videoId"] == PLAYER_FIXTURE_STREAM_ONLY_ID
    open_downloads()
    wait_for("opened Library Downloads", library_download_items, seconds=20)
    enable_library_notifications()
    tap_node("Notifications", "الإشعارات")
    tap_node("CP fixture")
    wait_for("Library Notifications routes to the same episode", lambda: any(
        re.search(r"S1\s*E2", node.get("text") or "") and ("Play" in (node.get("text") or "") or "تشغيل" in (node.get("text") or ""))
        for node in hierarchy().iter("node")
    ), seconds=20)
    print("Verified name autosave, independent opening check, targeted Library and account notifications, and distinct collections", flush=True)

    account_backup = f"{SHARED}/work/data/local-account/account.bin"
    wait_for("the local account is backed up to shared storage", lambda: shell(
        f"grep -aq 'Fixture Name' {account_backup} && echo ready || true"
    ), seconds=20)
    assert "Success" in adb("uninstall", PACKAGE)
    assert "Success" in adb("install", "-g", "apk/CN_Cinemana_arm64.apk")
    open_downloads()
    grant_storage()
    wait_for("account is restored just after granting storage, without restarting manually", lambda: (
        shell(f"grep -l 'Fixture Name' {account_file} 2>/dev/null || true")
    ), seconds=30)
    assert persisted()["lists"]["Notifications"][0]["videoId"] == PLAYER_FIXTURE_STREAM_ONLY_ID
    print("Verified permission regrant after reinstall restored the local account and inbox", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--live-cinemana-player", action="store_true")
    parser.add_argument("--download-interactions", action="store_true")
    parser.add_argument("--download-reliability", action="store_true")
    parser.add_argument("--download-playback-only", action="store_true")
    parser.add_argument("--download-player-engine", choices=("ExoPlayer", "Libmpv"), default="ExoPlayer")
    parser.add_argument("--player-subtitle-refresh", action="store_true")
    parser.add_argument("--player-subtitle-online", action="store_true")
    parser.add_argument("--player-subtitle-font", action="store_true")
    parser.add_argument("--player-ass-markup", action="store_true")
    parser.add_argument("--list-ui", action="store_true")
    parser.add_argument("--subtitle-recovery", action="store_true")
    parser.add_argument("--download-notifications", action="store_true")
    parser.add_argument("--player-settings", action="store_true")
    parser.add_argument("--local-account", action="store_true")
    parser.add_argument("--player-exact-seek", action="store_true")
    options = parser.parse_args()
    if options.player_settings:
        test_player_quality_settings()
        return
    if options.live_cinemana_player:
        test_live_cinemana_player()
        return
    if options.download_playback_only or options.player_subtitle_online or options.player_subtitle_font or options.player_ass_markup or options.player_exact_seek:
        verifies_subtitles = options.player_subtitle_refresh or options.player_subtitle_online or options.player_ass_markup or options.player_exact_seek
        if options.player_subtitle_font and (
            not verifies_subtitles or not (options.download_playback_only or options.player_subtitle_online)
        ):
            parser.error("--player-subtitle-font requires a subtitle playback fixture")
        test_player_fixture_playback(
            options.download_player_engine, verifies_subtitles, online=options.player_subtitle_online,
            verify_ass_font=options.player_subtitle_font, verify_ass_markup=options.player_ass_markup,
            verify_exact_seek=options.player_exact_seek,
        )
        return
    with tempfile.TemporaryDirectory(prefix="cn-arm64-fixture-") as storage:
        directory = pathlib.Path(storage)
        with http.server.ThreadingHTTPServer(("127.0.0.1", 0), MediaFixture) as server:
            server.media = prepare_media(directory / "fixture.mp4")
            srt = directory / "fixture.srt"
            srt.write_text("1\n00:00:00,000 --> 00:00:00,900\nStyled subtitle\n")
            ass = directory / "fixture.ass"
            run("ffmpeg", "-v", "error", "-i", str(srt), str(ass))
            server.ass = ass.read_bytes()
            server.large_ass = server.ass.replace(b"[Events]", (b"; fixture padding for large ASS\n" * 200_000) + b"[Events]", 1)
            assert len(server.large_ass) > 4 * 1024 * 1024
            server.failed_sidecar_attempts = 0
            server.offsets = []
            server.flaky_offsets = []
            server.ordered_requests = []
            server.ordered_video_gates = {
                route: (threading.Event(), threading.Event())
                for route in ("/ordered/s1e1.mp4", "/ordered/s1e50.mp4")
            }
            server.ordered_subtitle_release = threading.Event()
            server.failure_requested = threading.Event()
            worker = threading.Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                require_fixture_root()
                shell("svc power stayon true")
                shell("input keyevent KEYCODE_WAKEUP")
                shell("wm dismiss-keyguard")
                if options.local_account:
                    force_stop()
                    assert shell(f"pm clear --user 0 {PACKAGE}") == "Success"
                    seed_local_profile(directory)
                    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS")
                    verify_local_account(directory, server.server_address[1])
                    return
                if options.download_notifications:
                    force_stop()
                    seed_local_profile(directory)
                    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS")
                    shell(f"cmd appops set --uid {PACKAGE} MANAGE_EXTERNAL_STORAGE allow")
                    test_resume(server, directory, notifications_only=True)
                    return
                if options.subtitle_recovery:
                    force_stop()
                    seed_local_profile(directory)
                    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS")
                    shell(f"cmd appops set --uid {PACKAGE} MANAGE_EXTERNAL_STORAGE allow")
                    shell(f"cmd deviceidle whitelist +{PACKAGE}")
                    adb("reverse", f"tcp:{server.server_address[1]}", f"tcp:{server.server_address[1]}")
                    verify_recover_old_subtitle_failure(server, directory, server.server_address[1])
                    verify_ordered_batch(server, directory, server.server_address[1], subtitle_repair=True)
                    return
                if options.list_ui:
                    force_stop()
                    assert shell(f"pm clear --user 0 {PACKAGE}") == "Success"
                    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS")
                    verify_list_appearance(directory, server.server_address[1])
                    return
                category_failure = verify_direct_profile_start(directory, server.server_address[1])
                prepare_shared_storage(directory)
                output = test_resume(server, directory)
                verify_shared_storage_restore(directory, output, pathlib.Path("apk/CN_Cinemana_arm64.apk"), server)
                interaction_failure = None
                if options.download_interactions or options.download_reliability:
                    try:
                        verify_download_interactions(directory, server.server_address[1], options.download_reliability)
                    except AssertionError as error:
                        interaction_failure = error
                        print(f"Download interaction check failed: {error}", flush=True)
                if options.download_reliability:
                    try:
                        verify_active_download_removal(directory, server)
                    except AssertionError as error:
                        interaction_failure = interaction_failure or error
                        print(f"Active library removal check failed: {error}", flush=True)
                verify_batch_checkpoint(directory)
                verify_library_file_deletion()
                if interaction_failure is not None:
                    raise interaction_failure
                if category_failure is not None:
                    raise category_failure
            finally:
                server.shutdown()
                worker.join()


if __name__ == "__main__":
    main()
