#!/usr/bin/env python3
"""Generate the mechanical parts of the agent context pack.

Writes docs/context/file-index.md: every Kotlin file with its top-level
declarations and line numbers, every HTTP route, templates, static files and
tests. The curated context docs (architecture, calculations, ...) are written
by hand and explain the how/why; this index is the map for jumping straight to
the right file and line without reading the whole codebase.

Usage:
    python3 tools/context/build_context.py          # regenerate
    python3 tools/context/build_context.py --check  # exit 1 if the file is stale
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "docs" / "context" / "file-index.md"

KOTLIN_KEYWORDS = (
    "class",
    "interface",
    "object",
    "fun",
    "typealias",
    "val",
    "var",
)
MODIFIERS = (
    "public",
    "private",
    "internal",
    "protected",
    "abstract",
    "open",
    "sealed",
    "data",
    "enum",
    "value",
    "inner",
    "annotation",
    "expect",
    "actual",
    "inline",
    "suspend",
    "operator",
    "infix",
    "tailrec",
    "external",
    "override",
    "companion",
    "const",
    "lateinit",
)
# Top-level declarations start at column 0. Annotations may precede them on
# their own line (Kotlin style) or on the same line.
DECL_RE = re.compile(
    r"^(?P<mods>(?:(?:%s|[A-Za-z_][\w]*:?)\s+)*?)"
    r"(?P<kw>%s)\s+(?P<rest>.+)$"
    % ("|".join(MODIFIERS), "|".join(KOTLIN_KEYWORDS))
)
ANNOTATION_RE = re.compile(r"^@[A-Za-z_][\w.]*(?:\([^)]*\))?\s*(?P<rest>.*)$")
ROUTE_RE = re.compile(
    r'@(Get|Post|Put|Delete|Patch|Request)Mapping\(\s*(?:value\s*=\s*)?(?:\[)?"([^"]+)"'
)


def strip_comments(lines: list[str]) -> list[tuple[int, str]]:
    """Return (1-based line number, code) with block comments blanked out.

    Keeps simple string literals intact (they rarely contain /* or // at the
    start of a declaration line); this is a declaration extractor, not a parser.
    """
    out: list[tuple[int, str]] = []
    in_block = False
    for number, raw in enumerate(lines, 1):
        line = raw
        if in_block:
            end = line.find("*/")
            if end == -1:
                continue
            line = line[end + 2 :]
            in_block = False
        while "/*" in line:
            start = line.find("/*")
            end = line.find("*/", start + 2)
            if end == -1:
                line = line[:start]
                in_block = True
                break
            line = line[:start] + line[end + 2 :]
        code = line.split("//", 1)[0]
        out.append((number, code))
    return out


def clean_rest(kw: str, rest: str, mods: str = "") -> str:
    """The readable declaration head, without a body or long parameter list."""
    tokens = mods.split()
    prefix = ""
    if kw in ("class", "interface"):
        if "data" in tokens:
            prefix = "data "
        elif "enum" in tokens:
            prefix = "enum "
        elif "sealed" in tokens:
            prefix = "sealed "
        elif "value" in tokens:
            prefix = "value "
        elif "annotation" in tokens:
            prefix = "annotation "
    if kw in ("class", "interface", "object"):
        name = re.match(r"(?:<[^>]*>\s*)?([A-Za-z_][\w]*)", rest)
        return f"{prefix}{kw} {name.group(1)}" if name else f"{prefix}{kw} ?"
    if kw == "typealias":
        name = re.match(r"([A-Za-z_][\w]*)", rest)
        return f"typealias {name.group(1)}" if name else "typealias ?"
    if kw == "fun":
        head = re.split(r"[({=]", rest, 1)[0].strip()
        head = re.sub(r"\s+", " ", head)
        # fun <T> Receiver.name / fun name
        head = re.sub(r"^<[^>]+>\s*", "", head)
        return f"fun {head}" if head else "fun ?"
    return f"{kw} ?"


def kotlin_declarations(path: Path) -> list[tuple[int, str]]:
    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    decls: list[tuple[int, str]] = []
    pending_annotation = False
    for number, code in strip_comments(lines):
        if not code.strip():
            pending_annotation = False
            continue
        if code[0].isspace():
            continue
        m = ANNOTATION_RE.match(code)
        if m and not code.lstrip().startswith("@"):
            pending_annotation = True
            continue
        if m:
            pending_annotation = True
            rest = m.group("rest")
            if not rest.strip():
                continue
            code = rest
        else:
            pending_annotation = False
        dm = DECL_RE.match(code)
        if not dm:
            continue
        kw = dm.group("kw")
        if kw in ("val", "var"):
            # Top-level constants add noise; the file path is enough to find them.
            continue
        rest = dm.group("rest").strip()
        decls.append((number, clean_rest(kw, rest, dm.group("mods"))))
    return decls


def kotlin_routes(path: Path) -> list[tuple[int, str, str, str]]:
    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    routes: list[tuple[int, str, str, str]] = []
    start_re = re.compile(r"@(Get|Post|Put|Delete|Patch|Request)Mapping\b")
    # Class-level prefix, e.g. @RequestMapping("/garmin") directly above `class ...`.
    prefix = ""
    for idx, raw in enumerate(lines):
        if raw.lstrip().startswith("@RequestMapping") and re.search(r'"[^"]+"', raw):
            nxt = next((ln.strip() for ln in lines[idx + 1 :] if ln.strip()), "")
            if nxt.startswith("class "):
                m_path = re.search(r'"([^"]+)"', raw)
                prefix = m_path.group(1).rstrip("/") if m_path else ""
    i = 0
    while i < len(lines):
        code = lines[i].split("//", 1)[0]
        m = start_re.search(code)
        if not m:
            i += 1
            continue
        route_line = i + 1
        verb = m.group(1).upper()
        if verb == "REQUEST":
            verb = "ANY"
        # Join continuation lines until the annotation's parentheses balance.
        block = code[m.end() :]
        depth = block.count("(") - block.count(")")
        while depth > 0 and i + 1 < len(lines):
            i += 1
            nxt = lines[i].split("//", 1)[0]
            block += "\n" + nxt
            depth += nxt.count("(") - nxt.count(")")
        path_m = re.search(r'"([^"]+)"', block)
        if path_m:
            route_path = path_m.group(1)
            if prefix and not route_path.startswith(prefix + "/") and route_path != prefix:
                route_path = prefix + ("" if route_path.startswith("/") else "/") + route_path
            route = f"{verb} {route_path}"
        else:
            route = f"{verb} ?"
        # Find the method name; annotations may sit between the mapping and `fun`.
        j = i + 1
        method = "?"
        while j < len(lines):
            stripped = lines[j].strip()
            if stripped.startswith("fun "):
                name_match = re.match(r"fun\s+([A-Za-z_][\w]*)", stripped)
                method = name_match.group(1) if name_match else "?"
                break
            if stripped and not stripped.startswith("@") and not stripped.startswith("//"):
                break
            j += 1
        if method != "?":
            routes.append((route_line, route, path.name, method))
        i = max(i + 1, j)
    return routes


def rel(path: Path) -> str:
    return path.relative_to(ROOT).as_posix()


def section(title: str, items: list[str]) -> list[str]:
    out = [f"## {title}", ""]
    out.extend(items)
    out.append("")
    return out


def build() -> str:
    core_main = sorted((ROOT / "core/src/main/kotlin").rglob("*.kt"))
    runner_main = sorted((ROOT / "runner/src/main/kotlin").rglob("*.kt"))
    core_test = sorted((ROOT / "core/src/test/kotlin").rglob("*.kt"))
    runner_test = sorted((ROOT / "runner/src/test/kotlin").rglob("*.kt"))
    templates = sorted((ROOT / "runner/src/main/resources/templates").rglob("*.html"))
    static = sorted(
        p
        for p in (ROOT / "runner/src/main/resources/static").rglob("*")
        if p.is_file() and p.suffix not in (".woff2",) and p.name != "chart.umd.min.js"
    )

    def line_count(paths: list[Path]) -> int:
        return sum(sum(1 for _ in p.open(encoding="utf-8", errors="ignore")) for p in paths)

    lines: list[str] = []
    lines.append("# File index (generated)")
    lines.append("")
    lines.append(
        "> Generated by `python3 tools/context/build_context.py`. Do not edit by hand; re-run it after adding, "
        "renaming or moving a file, class or route. Curated explanations live in the other `docs/context/*.md` files."
    )
    lines.append("")
    lines.append(
        f"Scan: {len(core_main)} core files ({line_count(core_main)} lines), "
        f"{len(runner_main)} runner files ({line_count(runner_main)} lines), "
        f"{len(core_test) + len(runner_test)} test files, {len(templates)} templates, "
        f"{len(static)} static source files (chart.js vendor and fonts excluded)."
    )
    lines.append("")
    lines.append(
        "Search this file with `rg` before opening source: for example `rg -n \"Pattern|DailyAdvisor|/race\" "
        "docs/context/file-index.md`. The number before `:` is the declaration line in the source file."
    )
    lines.append("")

    def file_lines(paths: list[Path], base: Path, with_decls: bool = True) -> list[str]:
        out: list[str] = []
        current_package: str | None = None
        for path in paths:
            package = None
            for raw in path.read_text(encoding="utf-8", errors="replace").splitlines()[:5]:
                if raw.startswith("package "):
                    package = raw.split()[1]
                    break
            if package != current_package:
                current_package = package
                out.append("")
                out.append(f"### `{package or '(default package)'}`")
            decls = kotlin_declarations(path) if with_decls else []
            count = sum(1 for _ in path.open(encoding="utf-8", errors="ignore"))
            relpath = path.relative_to(ROOT).as_posix()
            decl_text = ", ".join(f"{name} (L{n})" for n, name in decls)
            out.append(f"- `{relpath}` ({count}L)" + (f": {decl_text}" if decl_text else ""))
        return out

    lines.extend(section("Core main — `core/src/main/kotlin`", file_lines(core_main, ROOT)))
    lines.extend(section("Runner main — `runner/src/main/kotlin`", file_lines(runner_main, ROOT)))

    # Routes, grouped by controller file.
    route_lines: list[str] = []
    current_file: str | None = None
    for path in runner_main:
        routes = kotlin_routes(path)
        if not routes:
            continue
        if rel(path) != current_file:
            current_file = rel(path)
            route_lines.append(f"- `{current_file}`:")
        for route_line, route, method_file, method in routes:
            route_lines.append(f"  - `{route}` → `{method}` (L{route_line})")
    lines.extend(section("HTTP routes (from controller annotations)", route_lines))

    # Templates and static.
    tpl_lines = []
    for p in templates:
        count = sum(1 for _ in p.open(encoding="utf-8", errors="ignore"))
        text = p.read_text(encoding="utf-8", errors="ignore")
        layout = (
            "layout"
            if ("~{layout}" in text or "layout:decorate" in text)
            else "standalone"
            if p.name in ("login.html", "register.html", "setup.html")
            else "fragment"
        )
        tpl_lines.append(f"- `templates/{p.name}` ({count}L, {layout})")
    lines.extend(section("Templates — `runner/src/main/resources/templates`", tpl_lines))

    static_lines = []
    for p in static:
        count = sum(1 for _ in p.open(encoding="utf-8", errors="ignore"))
        static_lines.append(f"- `static/{p.relative_to(ROOT / 'runner/src/main/resources/static').as_posix()}` ({count}L)")
    lines.extend(section("Static sources — CSS/JS", static_lines))

    # Tests: file with declarations, compact.
    test_lines: list[str] = []
    for base, paths in (
        ("core/src/test/kotlin", core_test),
        ("runner/src/test/kotlin", runner_test),
    ):
        test_lines.append(f"### `{base}`")
        for path in paths:
            decls = kotlin_declarations(path)
            count = sum(1 for _ in path.open(encoding="utf-8", errors="ignore"))
            decl_text = ", ".join(f"{name} (L{n})" for n, name in decls)
            test_lines.append(
                f"- `{base}/{path.relative_to(ROOT / base).as_posix()}` ({count}L)"
                + (f": {decl_text}" if decl_text else "")
            )
    lines.extend(section("Tests", test_lines))

    lines.append("")
    return "\n".join(lines)


def main() -> int:
    content = build()
    check = "--check" in sys.argv
    if check:
        if not OUT.exists() or OUT.read_text(encoding="utf-8") != content:
            print(f"{rel(OUT)} is stale; run: python3 tools/context/build_context.py")
            return 1
        print(f"{rel(OUT)} is up to date")
        return 0
    OUT.write_text(content, encoding="utf-8")
    print(f"wrote {rel(OUT)} ({len(content.splitlines())} lines, {len(content)} chars)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
