#!/usr/bin/env python3
"""Docs SSOT checker (stdlib only).

Checks over the SSOT doc set (README.md, SECURITY.md, docs/PRD.md, docs/TD.md,
docs/ARCHITECTURE.md, docs/PLATFORM.md, docs/RELEASING.md, docs/LLM_MEMORY.md):

- LINK: internal markdown links resolve, incl. #slug heading anchors.
- FIGURE: every figure (version / sdk / api / counts / percents / durations /
  schema / version-formula tokens) carries, on the same line, a resolvable
  path:symbol anchor (symbol must occur in the referenced file) or is in a
  fenced code block, or is labeled "example" on that line. A bare formula
  token (e.g. *10000 with no anchor) fails.
- DUP: one-owner duplication. The version formula is owned by docs/TD.md (TD7)
  plus .github/workflows/release.yml; the backup-format details are owned by
  docs/ARCHITECTURE.md. Restating them in other SSOT docs fails.
- COVERAGE: manifest activities must appear in PRD flows; every key_* code
  site must appear in some SSOT doc; every workflow file must appear in the
  TD6 section; every test file must appear in the TD8 section.

Usage: python3 scripts/check_docs.py [--root DIR]
Exit 1 with FAIL <TAG> lines on any violation; prints OK otherwise.
"""
import argparse
import re
import sys
from pathlib import Path

SSOT = [
    "README.md",
    "SECURITY.md",
    "docs/PRD.md",
    "docs/TD.md",
    "docs/ARCHITECTURE.md",
    "docs/PLATFORM.md",
    "docs/RELEASING.md",
    "docs/LLM_MEMORY.md",
]

LINK_RE = re.compile(r"!?\[[^\]]*\]\(([^)\s]+)(?:\s+\"[^\"]*\")?\)")
ANCHOR_RE = re.compile(
    r"([\w./-]+\.(?:java|kt|yml|yaml|gradle|xml|toml|md|txt))\:([A-Za-z_][\w.]*)"
)
COUNT_RES = [
    r"\b\d+\s+(?:distinct\s+)?(?:suites?|tests?|files?|workflows?|activities|keys?|warnings?|errors?|lines?|call sites)\b",
    r"\b\d+\s+definition lines\b",
]
FIGURE_RES = [
    r"\bAPI\s*\d+\b",
    r"\b(?:minSdk|targetSdk|compileSdk)\s*\d+\b",
    r"\bv?\d+\.\d+\.\d+\b",
    r"\b\d+\s+(?:distinct\s+)?(?:suites?|tests?|files?|workflows?|activities|keys?|warnings?|errors?|lines?|call sites)\b",
    r"\b\d+\s+definition lines\b",
    r"\b\d+(?:\.\d+)?\s*%",
    r"\b\d+\s*(?:ms|milliseconds?|seconds?|minutes?)\b",
    r"\b\d+\s*min\b",
    r"\*\s*10000\b|\b10000\s*\+",  # bare version formula token
    r"\bversionCode\s*=\s*\d+\b",
    r"\bDATABASE_VERSION\s*=\s*\d+\b",
    r"\bschema (?:version\s*)?v?\d+\b",
]
VERSION_FORMULA_RE = re.compile(r"\*\s*10000\b|\bX\s*\*\s*10000")
BACKUP_TOKEN_RE = re.compile(r"GMBK[12]\b|PBKDF2|V2_HEADER|MAGIC_V[12]|\b600_?000\b")


def slugify(heading):
    s = heading.strip().lower()
    s = re.sub(r"[^\w\s-]", "", s)
    s = re.sub(r"\s+", "-", s)
    return s


def headings_slugs(text):
    slugs = set()
    counts = {}
    in_fence = False
    for line in text.splitlines():
        if line.strip().startswith("```"):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        m = re.match(r"^#{1,6}\s+(.*\S)\s*#*\s*$", line)
        if m:
            base = slugify(re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", m.group(1)))
            n = counts.get(base, 0)
            counts[base] = n + 1
            slugs.add(base if n == 0 else f"{base}-{n}")
    return slugs


def iter_doc_lines(text):
    in_fence = False
    for i, line in enumerate(text.splitlines(), 1):
        if line.strip().startswith("```"):
            in_fence = not in_fence
            continue
        if not in_fence:
            yield i, line


class Checker:
    def __init__(self, root):
        self.root = Path(root)
        self.failures = []
        self.doc_texts = {}
        for rel in SSOT:
            p = self.root / rel
            if p.is_file():
                self.doc_texts[rel] = p.read_text(errors="replace")
        self._file_cache = {}

    def fail(self, tag, where, msg):
        self.failures.append(f"FAIL {tag} {where}: {msg}")

    def resolve_suffix(self, rel_path):
        p = self.root / rel_path
        if p.is_file():
            return p
        hits = [q for q in self.root.rglob(Path(rel_path).name)
                if str(q).endswith(rel_path)]
        return hits[0] if hits else None

    def _anchor_text(self, target):
        if target not in self._file_cache:
            self._file_cache[target] = target.read_text(errors="replace")
        return self._file_cache[target]

    def anchor_ok(self, line, is_count=False):
        anchors = ANCHOR_RE.findall(line)
        anchor_paths = {p for p, _ in anchors}
        # Input paths named on the line other than the anchors themselves.
        inputs = set()
        for tok in re.findall(r"[\w./*-]+\.(?:java|kt|xml|yml|yaml|gradle|toml|md|txt)", line):
            if tok not in anchor_paths:
                inputs.add(tok.split("*")[0].rstrip("/"))
        for tok in re.findall(r"[\w.-]+(?:/[\w.-]+)+/?", line):
            if tok not in anchor_paths and "://" not in tok:
                inputs.add(tok.split("*")[0].rstrip("/"))
        numbers = set(re.findall(r"\d+(?:\.\d+)*", line))
        for path, symbol in anchors:
            parts = path.split("/")
            if parts[0] in ("build", ".gradle") or parts[:2] == ["app", "build"]:
                continue  # generated/untracked root: never a derivation anchor
            target = self.resolve_suffix(path)
            if target is None:
                continue
            text = self._anchor_text(target)
            if symbol not in text:
                continue
            if is_count:
                # Derivation rule: when the line names formula inputs, the
                # anchor must live under one of them (wrong-symbol fails);
                # with no other input named, substring-resolves as before.
                if not inputs:
                    return True
                try:
                    rel = target.relative_to(self.root).as_posix()
                except ValueError:
                    rel = target.as_posix()
                for inp in inputs:
                    if rel == inp or rel.startswith(inp + "/") or inp.startswith(rel.rsplit("/", 1)[0] + "/"):
                        return True
                continue
            # Value-window rule (bounded): a symbol occurrence must sit
            # within 300 chars of one of the line's figure numbers.
            for m in re.finditer(re.escape(symbol), text):
                window = text[max(0, m.start() - 300): m.end() + 300]
                if any(n in window for n in numbers):
                    return True
        return False

    def check_links(self):
        slug_cache = {}
        for rel, text in self.doc_texts.items():
            doc_path = self.root / rel
            for i, line in iter_doc_lines(text):
                for target in LINK_RE.findall(line):
                    if re.match(r"^(https?://|mailto:|#?$)", target):
                        if target.startswith("#") and len(target) > 1:
                            self._check_anchor(rel, i, target[1:], doc_path, slug_cache)
                        continue
                    if "://" in target or target.startswith("mailto:"):
                        continue
                    file_part, _, anchor = target.partition("#")
                    if file_part:
                        dest = (doc_path.parent / file_part).resolve()
                        try:
                            dest.relative_to(self.root.resolve())
                            inside = True
                        except ValueError:
                            inside = False
                        if not inside or not dest.is_file():
                            self.fail("LINK", f"{rel}:{i}", f"unresolved link {target!r}")
                            continue
                        target_path = dest
                    else:
                        target_path = doc_path
                    if anchor:
                        self._check_anchor(rel, i, anchor, target_path, slug_cache)

    def _check_anchor(self, rel, i, anchor, target_path, slug_cache):
        key = str(target_path)
        if key not in slug_cache:
            slug_cache[key] = headings_slugs(target_path.read_text(errors="replace"))
        if anchor not in slug_cache[key]:
            self.fail("LINK", f"{rel}:{i}", f"no heading slug #{anchor} in {target_path.name}")

    def check_figures(self):
        for rel, text in self.doc_texts.items():
            for i, line in iter_doc_lines(text):
                if re.search(r"\bexample\b", line, re.I):
                    continue
                if any(re.search(p, line) for p in FIGURE_RES):
                    is_count = any(re.search(p, line) for p in COUNT_RES)
                    if not self.anchor_ok(line, is_count):
                        self.fail("FIGURE", f"{rel}:{i}",
                                  f"unanchored figure: {line.strip()[:120]}")

    def check_duplication(self):
        for rel, text in self.doc_texts.items():
            if rel not in ("README.md", "docs/RELEASING.md"):
                for i, line in enumerate(text.splitlines(), 1):
                    if "./gradlew" in line:
                        self.fail("DUP", f"{rel}:{i}",
                                  "build command restated outside sole Building owner (README.md)")
        for rel, text in self.doc_texts.items():
            for i, line in iter_doc_lines(text):
                if rel != "docs/TD.md" and VERSION_FORMULA_RE.search(line):
                    self.fail("DUP", f"{rel}:{i}",
                              "version formula restated outside TD7 owner (docs/TD.md)")
                if rel != "docs/ARCHITECTURE.md" and BACKUP_TOKEN_RE.search(line):
                    self.fail("DUP", f"{rel}:{i}",
                              "backup-format detail restated outside owner (docs/ARCHITECTURE.md)")

    def section(self, rel, marker):
        text = self.doc_texts.get(rel, "")
        lines = text.splitlines()
        start = None
        for idx, line in enumerate(lines):
            if re.match(r"^##\s+", line) and marker in line:
                start = idx
                break
        if start is None:
            return None
        end = len(lines)
        for idx in range(start + 1, len(lines)):
            if re.match(r"^##\s+", lines[idx]):
                end = idx
                break
        return "\n".join(lines[start:end])

    def check_coverage(self):
        all_docs = "\n".join(self.doc_texts.values())
        prd = self.doc_texts.get("docs/PRD.md", "")
        manifest = self.root / "app/src/main/AndroidManifest.xml"
        if manifest.is_file():
            for name in re.findall(r"<activity\b[^>]*android:name=\"([^\"]+)\"", manifest.read_text(errors="replace")):
                simple = name.rsplit(".", 1)[-1]
                if simple not in prd:
                    self.fail("COVERAGE", "docs/PRD.md",
                              f"manifest activity {simple} missing from PRD flows")
        src = self.root / "app/src/main"
        keys = set()
        if src.is_dir():
            for p in src.rglob("*"):
                if p.is_file() and p.suffix in (".java", ".kt", ".xml"):
                    keys.update(re.findall(r"key_[A-Za-z0-9_]+", p.read_text(errors="replace")))
        for k in sorted(keys):
            if k not in all_docs:
                self.fail("COVERAGE", "docs", f"key {k} has no doc site")
        td6 = self.section("docs/TD.md", "TD6")
        if td6 is None:
            self.fail("COVERAGE", "docs/TD.md", "TD6 section missing")
        else:
            wf_dir = self.root / ".github/workflows"
            if wf_dir.is_dir():
                for p in sorted(wf_dir.glob("*.yml")) + sorted(wf_dir.glob("*.yaml")):
                    if p.name not in td6:
                        self.fail("COVERAGE", "docs/TD.md TD6",
                                  f"workflow {p.name} missing from TD6")
        td8 = self.section("docs/TD.md", "TD8")
        if td8 is None:
            self.fail("COVERAGE", "docs/TD.md", "TD8 section missing")
        else:
            tests = []
            for base in ("app/src/test", "app/src/androidTest"):
                d = self.root / base
                if d.is_dir():
                    tests += sorted(d.rglob("*.java")) + sorted(d.rglob("*.kt"))
            for p in tests:
                if p.name not in td8:
                    self.fail("COVERAGE", "docs/TD.md TD8",
                              f"test file {p.name} missing from TD8 matrix")

    def run(self):
        self.check_links()
        self.check_figures()
        self.check_duplication()
        self.check_coverage()
        return self.failures


def main(argv=None):
    ap = argparse.ArgumentParser(description="Docs SSOT checker")
    ap.add_argument("--root", default=str(Path(__file__).resolve().parent.parent),
                    help="repo root (default: parent of scripts/)")
    args = ap.parse_args(argv)
    failures = Checker(args.root).run()
    for line in failures:
        print(line)
    if failures:
        print(f"check_docs: {len(failures)} failure(s)")
        return 1
    print("check_docs: OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
