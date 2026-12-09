#!/usr/bin/env python3
"""Builds the two release ZIPs from the p2 repository that tools/package.sh produced (the "portable" one).

  Portable (offline): the repository as built, no repository references and no remote locations.
  Standard:           the same bytes, except content.xml also references the online update site.
"""
import hashlib, io, re, sys, zipfile
from pathlib import Path

SITE = "https://01zhas.github.io/dbeaver-workspace-tabs/update/"
REMOTE = re.compile(r"https?://[^'\"<> ]+")


def fail(msg):
    sys.exit("release.py: " + msg)


def main(portable_src, out_dir, label):
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    portable = out / f"workspace-tabs-{label}-portable.zip"
    standard = out / f"workspace-tabs-{label}.zip"
    portable.write_bytes(Path(portable_src).read_bytes())
    with zipfile.ZipFile(portable) as z:
        names = z.namelist()
        for n in ("content.jar", "artifacts.jar"):
            with zipfile.ZipFile(io.BytesIO(z.read(n))) as inner:
                xml = inner.read(n.replace(".jar", ".xml")).decode()
            if "<references" in xml or REMOTE.search(xml):
                fail(f"{n} of the portable repository refers to a remote location")
    refs = (f"  <references size='2'>\n"
            f"    <repository uri='{SITE}' url='{SITE}' type='0' options='1'/>\n"
            f"    <repository uri='{SITE}' url='{SITE}' type='1' options='1'/>\n"
            f"  </references>\n")
    with zipfile.ZipFile(portable) as src, zipfile.ZipFile(standard, "w", zipfile.ZIP_DEFLATED) as dst:
        for info in src.infolist():
            data = src.read(info.filename)
            if info.filename == "content.jar":
                buf = io.BytesIO()
                with zipfile.ZipFile(io.BytesIO(data)) as inner, zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as w:
                    for e in inner.infolist():
                        body = inner.read(e.filename)
                        if e.filename == "content.xml":
                            t = body.decode()
                            if "  </properties>\n" not in t:
                                fail("unexpected content.xml layout")
                            body = t.replace("  </properties>\n", "  </properties>\n" + refs, 1).encode()
                        w.writestr(e, body)
                data = buf.getvalue()
            dst.writestr(info, data)
    sums = "".join(f"{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}\n" for p in (standard, portable))
    (out / "SHA256SUMS.txt").write_text(sums)
    print(sums, end="")


if __name__ == "__main__":
    main(*sys.argv[1:4])
