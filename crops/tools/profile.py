#!/usr/bin/env python3
"""Profile the exact FFmpeg command lines the tests ran (app/build/ffmpeg-commands.jsonl, and
app/build/ffmpeg-commands-compress.jsonl for the Compress tab's presets).

Picks the heaviest command of each kind (thumbnails, export, rotation remux, loudness meter, each
compression preset), runs it with hyperfine (wall time) and perf (CPU time per FFmpeg thread), and
prints the results.

  FFMPEG_DIR=... CROPS_TEST_VIDEO=... ./gradlew testDebugUnitTest --tests dev.crops.ExportTest --tests dev.crops.CompressTest
  FFMPEG_DIR=... CROPS_TEST_VIDEO=... python3 tools/profile.py [kind ...]

Needs hyperfine; perf is optional (software events work inside VMs).
"""
import json, os, shlex, shutil, subprocess, sys, tempfile

ffmpeg = os.path.join(os.environ["FFMPEG_DIR"], "ffmpeg")
video = os.environ["CROPS_TEST_VIDEO"]
here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
def load(name):
    path = os.path.join(here, "app/build", name)
    return [json.loads(l) for l in open(path)] if os.path.exists(path) else []
cmds = load("ffmpeg-commands.jsonl") + load("ffmpeg-commands-compress.jsonl")
work = tempfile.mkdtemp(prefix="crops-profile-")

def kind(c):
    if "-map_metadata" in c and "-display_rotation:v:0" not in c:  # a Compress preset: named by its output
        return "compress:" + os.path.splitext(os.path.basename(c[-1]))[0]
    if any("ebur128" in a for a in c): return "loudness"
    if "rgb565le" in c: return "thumbs"
    if "-display_rotation:v:0" in c: return "remux"
    if c[-1].endswith("encoded.mp4"): return "export"

def weight(c):  # seconds of video the command reads
    return sum(float(c[i + 1]) for i, a in enumerate(c) if a == "-t") or 1

def local(a):  # single-use test inputs -> the clip; test scratch -> a fresh temp dir
    if a.startswith("once:"): return video
    if a.startswith("/") and ("/scratch/" in a or "crops-compress-test" in a): return os.path.join(work, os.path.basename(a))
    return a

picked = {}
for c in cmds:
    k = kind(c)
    if k and (k not in picked or weight(c) > weight(picked[k])): picked[k] = c

def works(p): return subprocess.run([p, "--version"], capture_output=True).returncode == 0
lt = "/usr/lib/linux-tools"  # Ubuntu's /usr/bin/perf is a wrapper that refuses unknown (VM) kernels
perf = next((p for p in [shutil.which("perf")] + [os.path.join(lt, d, "perf") for d in sorted(os.listdir(lt) if os.path.isdir(lt) else [])]
             if p and works(p)), None)
def strip(c):  # the test engine's own progress options are not part of the app's command
    out, skip = [], 0
    for a in c:
        if skip: skip -= 1; continue
        if a in ("-progress", "-stats_period"): skip = 1; continue
        if a != "-benchmark": out.append(a)
    return out

order = ["thumbs", "export", "remux", "loudness"] + sorted(k for k in picked if k.startswith("compress:"))
wanted = sys.argv[1:] or order
for k in order:
    if k not in picked or k not in wanted: continue
    line = shlex.join([ffmpeg] + [local(a) for a in strip(picked[k])])
    print(f"\n## {k}: {weight(picked[k]):.2f} s of video\n{line}\n")
    runs = "3" if k.startswith("compress:") else "8"  # x265 runs take seconds each
    subprocess.run(["hyperfine", "-N", "-w", "1", "-r", runs, "--output=null", line], check=True)
    if perf:
        data = os.path.join(work, k + ".perf")
        subprocess.run([perf, "record", "-q", "-e", "cpu-clock", "-F", "2000", "-o", data, "--"] + shlex.split(line),
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        rep = subprocess.run([perf, "report", "-i", data, "--stdio", "--sort", "comm"], capture_output=True, text=True).stdout
        print("CPU per FFmpeg thread:\n" + "\n".join(l for l in rep.splitlines() if l.strip() and not l.startswith("#"))[:900])
shutil.rmtree(work)
