#!/usr/bin/env python3
"""Profile the exact FFmpeg command lines the tests ran (app/build/ffmpeg-commands.jsonl).

Picks the heaviest command of each kind (thumbnails, export, rotation remux), runs it with
hyperfine (wall time) and perf (CPU time per FFmpeg thread), and prints the results.

  FFMPEG_DIR=... CROPS_TEST_VIDEO=... ./gradlew testDebugUnitTest --tests dev.crops.ExportTest
  FFMPEG_DIR=... CROPS_TEST_VIDEO=... python3 tools/profile.py

Needs hyperfine; perf is optional (software events work inside VMs).
"""
import json, os, shlex, shutil, subprocess, sys, tempfile

ffmpeg = os.path.join(os.environ["FFMPEG_DIR"], "ffmpeg")
video = os.environ["CROPS_TEST_VIDEO"]
here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
cmds = [json.loads(l) for l in open(os.path.join(here, "app/build/ffmpeg-commands.jsonl"))]
work = tempfile.mkdtemp(prefix="crops-profile-")

def kind(c):
    if "rgb565le" in c: return "thumbs"
    if "-display_rotation:v:0" in c: return "remux"
    if c[-1].endswith("encoded.mp4"): return "export"

def weight(c):  # seconds of video the command reads
    return sum(float(c[i + 1]) for i, a in enumerate(c) if a == "-t") or 1

def local(a):  # single-use test inputs -> the clip; test scratch -> a fresh temp dir
    if a.startswith("once:"): return video
    if a.startswith("/") and "/scratch/" in a: return os.path.join(work, os.path.basename(a))
    return a

picked = {}
for c in cmds:
    k = kind(c)
    if k and (k not in picked or weight(c) > weight(picked[k])): picked[k] = c

def works(p): return subprocess.run([p, "--version"], capture_output=True).returncode == 0
lt = "/usr/lib/linux-tools"  # Ubuntu's /usr/bin/perf is a wrapper that refuses unknown (VM) kernels
perf = next((p for p in [shutil.which("perf")] + [os.path.join(lt, d, "perf") for d in sorted(os.listdir(lt) if os.path.isdir(lt) else [])]
             if p and works(p)), None)
for k in ["thumbs", "export", "remux"]:
    if k not in picked: continue
    line = shlex.join([ffmpeg] + [local(a) for a in picked[k] if a != "-benchmark"])
    print(f"\n## {k}: {weight(picked[k]):.2f} s of video\n{line}\n")
    subprocess.run(["hyperfine", "-N", "-w", "1", "-r", "8", "--output=null", line], check=True)
    if perf:
        data = os.path.join(work, k + ".perf")
        subprocess.run([perf, "record", "-q", "-e", "cpu-clock", "-F", "2000", "-o", data, "--"] + shlex.split(line),
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        rep = subprocess.run([perf, "report", "-i", data, "--stdio", "--sort", "comm"], capture_output=True, text=True).stdout
        print("CPU per FFmpeg thread:\n" + "\n".join(l for l in rep.splitlines() if l.strip() and not l.startswith("#"))[:900])
shutil.rmtree(work)
