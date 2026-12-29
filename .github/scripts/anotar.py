#!/usr/bin/env python3
"""Publica los errores de una corrida como anotaciones de GitHub.

Uso: anotar.py SALIDA_DE_GRADLE...

Lee la salida de Gradle (errores de compilación de Kotlin), los informes de las pruebas
(JUnit) y el de lint. GitHub muestra hasta 10 anotaciones de error por paso: van primero
las de compilación, y las pruebas que fallan se agrupan por clase.
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

MAX = 10
ROOT = os.getcwd()


def esc(text, prop=False):
    text = text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    return text.replace(":", "%3A").replace(",", "%2C") if prop else text


def rel(path):
    return os.path.relpath(path, ROOT) if os.path.isabs(path) else path


def compile_errors(logs):
    seen = []
    for log in logs:
        with open(log, encoding="utf-8", errors="replace") as f:
            for line in f:
                m = re.match(r"e: (?:file://)?(/.+?\.kts?):(\d+):(\d+):? (.*)", line)
                if m:
                    item = ("Compilación", rel(m[1]), m[2], m[4].strip())
                    if item not in seen:
                        seen.append(item)
    return seen


def gradle_failure(logs):
    """El motivo que da Gradle, para cuando no hay nada más preciso."""
    for log in logs:
        with open(log, encoding="utf-8", errors="replace") as f:
            m = re.search(r"\* What went wrong:\n(.*?)\n\* Try:", f.read(), re.S)
        if m:
            yield ("Gradle", None, None, m[1].strip()[:3000])


def source_of(cls):
    path = cls.replace(".", "/")
    found = glob.glob(f"*/src/*/*/{path}.kt")
    return found[0] if found else None


def test_failures():
    for report in sorted(glob.glob("*/build/test-results/**/*.xml", recursive=True)):
        suite = ET.parse(report).getroot()
        cls, lines, first = suite.get("name", "?"), [], None
        for case in suite.iter("testcase"):
            for bad in list(case.findall("failure")) + list(case.findall("error")):
                text = bad.text or ""
                m = re.search(re.escape(cls.split(".")[-1]) + r"\.kt:(\d+)", text)
                first = first or (m and m[1])
                why = (bad.get("message") or text).strip().splitlines()
                lines.append(f"{case.get('name')} (línea {m[1] if m else '?'}): {why[0][:400] if why else '?'}")
        if lines:
            yield ("Pruebas: " + cls.split(".")[-1], source_of(cls), first, "\n".join(lines))


def lint_errors():
    for report in glob.glob("*/build/reports/lint-results-*.xml"):
        for issue in ET.parse(report).getroot().iter("issue"):
            if issue.get("severity") in ("Error", "Fatal"):
                loc = issue.find("location")
                yield ("Lint: " + issue.get("id", "?"), rel(loc.get("file")) if loc is not None else None,
                       loc.get("line") if loc is not None else None, issue.get("message", ""))


def main():
    logs = [p for p in sys.argv[1:] if os.path.exists(p)]
    found = compile_errors(logs) + list(test_failures()) + list(lint_errors())
    if not found:
        found = list(gradle_failure(logs))
    if len(found) > MAX:
        rest = found[MAX - 1:]
        found = found[:MAX - 1] + [("Y más", None, None, "\n".join(f"{t}: {f}:{n} {m}" for t, f, n, m in rest)[:3000])]
    for title, file, line, message in found:
        props = [f"title={esc(title, True)}"]
        if file:
            props.append(f"file={esc(file, True)}")
        if line:
            props.append(f"line={line}")
        print(f"::error {','.join(props)}::{esc(message)}")


main()
