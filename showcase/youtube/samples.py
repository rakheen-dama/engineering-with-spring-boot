#!/usr/bin/env python3
"""Four sample clips for an empty shelf (contracts/README.md, "Sample clips").

run.sh starts this in the background once the app is up; on k3d deploy/k3d.sh does, for the two short ones. Made with ffmpeg's own
test sources, by processing-service's image, and uploaded the way the page does it: announced, sent to storage in parts, finished.
Nothing is written to this disk.
"""
import fcntl
import hashlib
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request

APP = os.environ.get("SAMPLES_APP", "http://localhost:31100")
IMAGE = "showcase-youtube/processing-service"
# What runs a command in Postgres' container. deploy/k3d.sh has kubectl's.
IN_POSTGRES = os.environ.get("SAMPLES_IN_POSTGRES", "docker exec showcase-youtube-postgres-1").split()
MIB = 1 << 20

# Who uploads it, title, summary, seconds, ffmpeg's source for the picture, and for the sound. The short ones first.
CLIPS = [
    ("tomas", "Cellular automaton, 12 s", "How one simple rule, row by row, fills a picture.", 12,
     "cellauto=size=320x180:rate=25:rule=110:random_seed=7:random_fill_ratio=0.5,scale=1280:720:flags=neighbor",
     "sine=frequency=330:beep_factor=3"),
    ("mara", "Colour bars, 20 s", "What a screen should show before you trust its colours.", 20,
     "smptehdbars=size=1280x720:rate=25", "sine=frequency=1000,volume=0.3"),
    ("tomas", "Mandelbrot zoom, 30 s", "The closer you look at the edge, the more edge there is.", 30,
     "mandelbrot=size=1280x720:rate=25:maxiter=1000", "sine=frequency=110:beep_factor=2"),
    ("mara", "Test pattern, 90 s", "Watch the quality change: every second has its number in the picture.", 90,
     "testsrc2=size=1280x720:rate=25", "sine=frequency=440:beep_factor=4"),
]


def main():
    script = open(__file__)
    try:
        fcntl.flock(script, fcntl.LOCK_EX | fcntl.LOCK_NB)      # until this process ends: two `up` make one set
    except BlockingIOError:
        print("sample clips: already being made")
        return
    if rows() != 0:
        print("sample clips: there are clips already")
        return
    some = CLIPS[:int(os.environ.get("SAMPLES_COUNT", len(CLIPS)))]
    for maker, title, summary, seconds, picture, sound in some:
        clip = make(seconds, picture, sound)
        print(f"sample clips: uploading {title} ({len(clip) / 1e6:.1f} MB)", flush=True)
        upload(maker, title, summary, clip)
    print(f"sample clips: all {len(some)} are uploaded", flush=True)


def rows():
    return int(subprocess.run([*IN_POSTGRES, "psql", "-U", "postgres", "-d", "videos", "-XtAc", "SELECT count(*) FROM clips"],
                              check=True, capture_output=True, text=True).stdout)


def make(seconds, picture, sound):
    """As Matroska, because ffmpeg can write that to a pipe."""
    return subprocess.run(
        ["docker", "run", "--rm", "--network", "none", "--memory", "512m", "--cpus", "2", "--read-only", "--cap-drop", "ALL",
         "--security-opt", "no-new-privileges:true", "--entrypoint", "/usr/bin/ffmpeg", IMAGE,
         "-hide_banner", "-nostdin", "-loglevel", "error", "-f", "lavfi", "-i", picture, "-f", "lavfi", "-i", sound,
         "-t", str(seconds), "-c:v", "libx264", "-preset", "veryfast", "-threads", "2", "-pix_fmt", "yuv420p", "-g", "50",
         "-c:a", "aac", "-b:a", "128k", "-f", "matroska", "pipe:1"],
        check=True, stdout=subprocess.PIPE).stdout


def upload(maker, title, summary, file):
    fingerprint = hashlib.sha256(f"{len(file)}\n".encode() + file[:MIB] + file[-MIB:]).hexdigest()
    opened = api(maker, "POST", "/api/uploads", {"title": title, "summary": summary, "sizeBytes": len(file), "fingerprint": fingerprint})
    path, size = f"/api/uploads/{opened['clipId']}", opened["partBytes"]
    for part in range(1, opened["parts"] + 1):
        address = api(maker, "POST", path + "/addresses", {"fingerprint": fingerprint, "parts": [part]})["items"][0]["url"]
        _, headers = send("PUT", address, file[(part - 1) * size:part * size])
        api(maker, "PUT", f"{path}/parts/{part}", {"etag": headers["ETag"]})
    api(maker, "POST", path + "/finish")


def api(person, method, path, body=None):
    headers = {"X-Acting-As": person, "Content-Type": "application/json"}
    answer, _ = send(method, APP + path, None if body is None else json.dumps(body).encode(), headers)
    return json.loads(answer)


DIRECT = urllib.request.build_opener(urllib.request.ProxyHandler({}))      # localhost, whatever proxy this machine has


def send(method, address, body=None, headers=None):
    with DIRECT.open(urllib.request.Request(address, body, headers or {}, method=method), timeout=120) as answer:
        return answer.read(), answer.headers


if __name__ == "__main__":
    try:
        main()
    except urllib.error.HTTPError as e:         # never its address: one of storage's is a permission
        sys.exit(f"sample clips: given up, {e.code} {e.read(500).decode(errors='replace')}")
    except (urllib.error.URLError, OSError, subprocess.CalledProcessError) as e:
        sys.exit(f"sample clips: given up, {type(e).__name__}: {e}")
