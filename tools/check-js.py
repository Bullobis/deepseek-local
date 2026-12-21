#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从（已打补丁的）index.html 里抽出每一段 <script>，逐段交给 `node --check` 做语法检查。

用法：python3 tools/check-js.py <html 文件>
依赖：本机有 node（Node.js 16+）。
"""
import io, os, re, subprocess, sys, tempfile

def main():
    if len(sys.argv) < 2:
        print("usage: check-js.py <index.html>"); return 2
    path = sys.argv[1]
    s = io.open(path, encoding="utf-8").read()
    scripts = re.findall(r"<script[^>]*>(.*?)</script>", s, re.S)
    if not scripts:
        print("no <script> found in", path); return 2
    bad = 0
    for i, sc in enumerate(scripts):
        fd, tmp = tempfile.mkstemp(suffix=".js")
        try:
            os.write(fd, sc.encode("utf-8")); os.close(fd)
            r = subprocess.run(["node", "--check", tmp], capture_output=True, text=True)
            if r.returncode != 0:
                bad += 1
                print("SYNTAX FAIL script #%d (%d chars):\n%s" % (i, len(sc), r.stderr[:1200]))
            else:
                print("ok  script #%d (%d chars)" % (i, len(sc)))
        finally:
            try: os.remove(tmp)
            except OSError: pass
    print("checked %d scripts, %d failed" % (len(scripts), bad))
    return 1 if bad else 0

if __name__ == "__main__":
    sys.exit(main())