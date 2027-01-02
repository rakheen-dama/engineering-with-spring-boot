#!/usr/bin/env python3
"""Something to look at on the first visit (contracts/README.md, "Samples"): six photos, three short videos, and who follows whom
among the five.

run.sh starts this in the background once the app is up; nobody waits for it. Only an app that nobody has used gets any. Made with
ffmpeg's own test sources, by processing-service's image, and posted the way the page does it: announced, sent through the
upload door in parts, finished. Each sample has a key of its own that never changes, so a run that was broken off goes on where it
was; the follows come last, and once there is one this does nothing any more. Nothing is written to this disk. The last line says
how it ended: done, given up, or nothing to do.
"""
import fcntl
import hashlib
import json
import os
import signal
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid

APP = os.environ.get("SAMPLES_APP", "http://localhost:31100")
IMAGE = os.environ.get("SAMPLES_IMAGE", "showcase-instagram/processing-service")
SECONDS = int(os.environ.get("SAMPLES_SECONDS", "900"))      # for all of it
MIB = 1 << 20

# Ana doesn't follow Dan, nor anybody the rest: whom to follow is left to find out.
FOLLOWS = {"ana": ["ben", "cleo", "the-gallery"], "ben": ["ana", "the-gallery"], "cleo": ["ana", "dan"], "dan": ["ben", "the-gallery"]}

JPEG = ["-c:v", "mjpeg", "-q:v", "3", "-pix_fmt", "yuvj420p", "-f", "image2pipe"]
PNG = ["-c:v", "png", "-pix_fmt", "rgb24", "-f", "image2pipe"]
WEBP = ["-c:v", "libwebp", "-quality", "90", "-f", "webp"]

# Who posts it, caption, ffmpeg's source, what it is written as. The same file each time, or its key would stand for two: whatever is
# random has a seed.
PHOTOS = [
    ("the-gallery", "Seahorse valley. The closer you look at the edge, the more edge there is.",
     "mandelbrot=size=1600x1200:start_x=-0.7436:start_y=-0.1318:start_scale=0.012:maxiter=2000:outer=normalized_iteration_count", JPEG),
    ("ben", "No filter.",
     "gradients=size=1440x1800:type=linear:nb_colors=4:c0=0x1b2a49:c1=0xc8553d:c2=0xf28f3b:c3=0xffd5c2:x0=0:y0=0:x1=300:y1=1800:seed=1", JPEG),
    ("cleo", "One rule, row by row. Rule 30, to be exact.",
     "cellauto=size=216x216:rule=30:random_seed=7:random_fill_ratio=0.5,scale=1080:1080:flags=neighbor", PNG),
    ("dan", "Stare at the middle. Now look away.",
     "zoneplate=size=1200x1200:kx2=420:ky2=420", WEBP),
    ("ana", "Looked up from my phone for once.",
     "gradients=size=1600x1066:type=radial:nb_colors=3:c0=0xfff1c9:c1=0x5fa8d3:c2=0x1b4965:x0=1150:y0=300:x1=1600:y1=1066:seed=1", JPEG),
    ("the-gallery", "Triangles, all the way down.",
     "sierpinski=size=1400x1000:type=triangle:seed=3,negate", PNG),
]

# The same, and its length in seconds and the source of its sound.
VIDEOS = [
    ("cleo", "Falling in, slowly.", "mandelbrot=size=1280x720:rate=25:maxiter=800", 8, "sine=frequency=110:beep_factor=2,volume=0.3"),
    ("ben", "They're alive!",
     "life=size=180x320:rate=12:random_seed=11:random_fill_ratio=0.3:mold=20:life_color=0xf28f3b:death_color=0x1b2a49:mold_color=0x0f1830,"
     "scale=720:1280:flags=neighbor,fps=24", 10, None),
    ("the-gallery", "Every second has its number in the picture.", "testsrc2=size=1280x720:rate=25", 12, "sine=frequency=440:beep_factor=4,volume=0.3"),
]


class GivenUp(Exception):
    """With words that may be shown."""


class NothingToDo(Exception):
    """The same."""


def main():
    """How many are posted, of how many."""
    script = open(__file__)
    fcntl.flock(script, fcntl.LOCK_EX)           # until this process ends: the second of two `up` finds everything done
    wait_for_everybody()
    samples = [(person, f"halfstop-sample-{number}", kind, caption, how) for number, (kind, person, caption, *how) in
               enumerate([("photo", *photo) for photo in PHOTOS] + [("video", *video) for video in VIDEOS], start=1)]
    ours = {person: {draft_id(who, key) for who, key, *_ in samples if who == person} for person in people()}
    for person, key, kind, caption, how in samples:
        unused(ours)
        post(person, key, kind, caption, how)
    ended = [outcome(person, draft_id(person, key)) for person, key, *_ in samples]
    unused(ours)
    for person, others in FOLLOWS.items():
        for other in others:
            api(person, "PUT", f"/api/people/{other}/follow")
    return ended.count("posted"), len(ended)


def say(what):
    print("samples: " + what, flush=True)


def people():
    return [person["id"] for person in api("ana", "GET", "/api/people")["items"]]


def wait_for_everybody():
    """follow-service puts the accounts in by itself, a moment after it is ready."""
    until = time.monotonic() + 60
    while True:
        try:
            if len(people()) >= 5:
                return
        except urllib.error.HTTPError as e:
            if e.code != 401 and e.code < 500:
                raise
        if time.monotonic() > until:
            raise GivenUp("the five people aren't there")
        time.sleep(1)


def unused(ours):
    """Goes on only if none of the five follows anybody, or has, and there is no draft and no post but ours."""
    if any(person["following"] for person in api("ana", "GET", "/api/people")["items"]):
        raise NothingToDo("somebody follows somebody")
    for person, drafts in ours.items():
        if api(person, "GET", "/api/feed/newest")["revision"]:
            raise NothingToDo("somebody has followed somebody before")
        if any(draft["id"] not in drafts for draft in api(person, "GET", "/api/drafts")["items"]):
            raise NothingToDo("somebody is posting")
        posts = {post["id"] for post in api(person, "GET", f"/api/people/{person}/posts?limit=50")["items"]}
        for draft in filter(None, [look(person, draft) for draft in drafts] if posts else []):       # after the posts: one may just be made
            posts.discard(draft["postId"])
        if posts:
            raise NothingToDo("somebody has posted")


def draft_id(person, key):
    """contracts/drafts.md, "The draft's id"."""
    made = bytearray(hashlib.sha256(f"{person}\n{key}".encode()).digest()[:16])
    made[6] = made[6] & 0x0f | 0x80
    made[8] = made[8] & 0x3f | 0x80
    return str(uuid.UUID(bytes=bytes(made)))


def look(person, draft):
    """None if it isn't there: not announced yet, or discarded."""
    try:
        return api(person, "GET", f"/api/drafts/{draft}")
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
        return None


def photo(source, encoding):
    return ffmpeg("-f", "lavfi", "-i", source, "-frames:v", "1", *encoding)


def video(source, seconds, sound):
    """As Matroska, because ffmpeg can write that to a pipe."""
    sounds = [] if sound is None else ["-f", "lavfi", "-i", sound, "-c:a", "aac", "-b:a", "96k"]
    return ffmpeg("-f", "lavfi", "-i", source, *sounds, "-t", str(seconds), "-c:v", "libx264", "-preset", "veryfast", "-threads", "1",
                  "-pix_fmt", "yuv420p", "-g", "50", "-fflags", "+bitexact", "-flags:v", "+bitexact", "-flags:a", "+bitexact", "-f", "matroska")


def ffmpeg(*arguments):
    return subprocess.run(
        ["docker", "run", "--rm", "--network", "none", "--memory", "512m", "--cpus", "1", "--read-only", "--cap-drop", "ALL",
         "--security-opt", "no-new-privileges:true", "--entrypoint", "/usr/bin/ffmpeg", IMAGE,
         "-hide_banner", "-nostdin", "-loglevel", "error", *arguments, "pipe:1"],
        check=True, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE).stdout


def post(person, key, kind, caption, how):
    """Announces it and sends what storage hasn't got yet. The post itself comes when its media are ready."""
    path = f"/api/drafts/{draft_id(person, key)}"
    before = look(person, draft_id(person, key))
    if before and before["status"] != "uploading":
        return
    file = photo(*how) if kind == "photo" else video(*how)
    say(f"{person} posts a {kind} ({len(file) / 1e6:.2f} MB)")
    fingerprint = hashlib.sha256(f"{len(file)}\n".encode() + file[:MIB] + file[-MIB:]).hexdigest()
    try:
        api(person, "POST", "/api/drafts", {"kind": kind, "caption": caption, "sizeBytes": len(file), "fingerprint": fingerprint},
            {"Idempotency-Key": key})
    except urllib.error.HTTPError as e:
        if e.code not in (400, 404):
            raise
        say("it was discarded, or begun with another ffmpeg: left out")
        return
    upload = api(person, "GET", path + "/upload")
    size = upload["partBytes"]
    for part in upload["missing"]:
        address = api(person, "POST", path + "/addresses", {"fingerprint": fingerprint, "parts": [part]})["items"][0]["url"]
        _, headers = send("PUT", address, file[(part - 1) * size:part * size])
        api(person, "PUT", f"{path}/parts/{part}", {"etag": headers["ETag"]})
    api(person, "POST", path + "/finish")


def outcome(person, draft):
    while True:
        now = look(person, draft)
        if now is None or now["status"] in ("posted", "refused", "uploading"):
            if now and now["refusal"]:
                say(f"one of {person}'s is refused: {now['refusal']['text']}")
            return now["status"] if now else "left out"
        time.sleep(2)


def api(person, method, path, body=None, headers=None):
    answer, _ = send(method, APP + path, None if body is None else json.dumps(body).encode(),
                     {"X-Acting-As": person, "Content-Type": "application/json", **(headers or {})})
    return json.loads(answer)


DIRECT = urllib.request.build_opener(urllib.request.ProxyHandler({}))      # localhost, whatever proxy this machine has


def send(method, address, body=None, headers=None):
    with DIRECT.open(urllib.request.Request(address, body, headers or {}, method=method), timeout=30) as answer:
        return answer.read(), answer.headers


def end(signum, _):
    raise GivenUp(f"not done after {SECONDS} s" if signum == signal.SIGALRM else "stopped")


def run():
    """The last line, and the exit code."""
    try:
        posted, all_of_them = main()
        return f"done: {posted} of {all_of_them} are posted", 0 if posted == all_of_them else 1
    except NothingToDo as e:
        return f"nothing to do: {e}", 0
    except GivenUp as e:
        return f"given up: {e}", 1
    except urllib.error.HTTPError as e:         # the upload door's addresses are permissions, and storage may repeat them
        try:
            said = e.read(500).decode(errors="replace") if e.url.startswith(APP + "/api/") else "at the upload door"
        except Exception:
            said = ""
        return f"given up: {e.code} {' '.join(said.split())}", 1
    except urllib.error.URLError as e:
        return f"given up: {e.reason}", 1
    except Exception as e:                      # its words may have an address in them
        return f"given up: {type(e).__name__}", 1


if __name__ == "__main__":
    for signum in (signal.SIGALRM, signal.SIGTERM, signal.SIGINT):
        signal.signal(signum, end)
    signal.alarm(SECONDS)
    line, code = run()
    signal.alarm(0)
    say(line)
    sys.exit(code)
