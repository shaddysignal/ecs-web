#!/usr/bin/env python3
"""Export docs/QUIZ.md to an Anki-importable text file.

Run from the repo root after any QUIZ.md change:

    python3 scripts/export-anki.py

Output: docs/anki/ecs-web-quiz.txt — import into Anki via File > Import,
which picks up the #separator/#html/#tags headers automatically. The first
field (Q-number + question) is the dedupe key: re-importing with
"Update existing notes" refreshes answers without duplicating cards.
"""
import re
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
QUIZ = REPO_ROOT / "docs" / "QUIZ.md"
OUT = REPO_ROOT / "docs" / "anki" / "ecs-web-quiz.txt"

QUESTION_RE = re.compile(r"^\*\*Q(\d+)\.\*\*\s*(.*)")
SECTION_RE = re.compile(r"^## (.+)")
ADR_TAG_RE = re.compile(r"ADR (\d+)")


def md_to_html(text: str) -> str:
    text = re.sub(r"`([^`]+)`", r"<code>\1</code>", text)
    text = re.sub(r"\*\*([^*]+)\*\*", r"<b>\1</b>", text)
    return text.replace("\t", " ").strip()


def parse(lines):
    section = ""
    cards = []
    i = 0
    while i < len(lines):
        line = lines[i]
        if m := SECTION_RE.match(line):
            if m.group(1).strip() == "Quiz history":
                break
            section = m.group(1).strip()
        elif m := QUESTION_RE.match(line):
            num, first = m.group(1), m.group(2)
            question = [first]
            i += 1
            while i < len(lines) and "<details>" not in lines[i]:
                question.append(lines[i])
                i += 1
            answer = []
            while i < len(lines) and "</details>" not in lines[i]:
                stripped = re.sub(r"<details>|<summary>Answer</summary>", "", lines[i])
                answer.append(stripped)
                i += 1
            cards.append((int(num), section, " ".join(q.strip() for q in question if q.strip()),
                          " ".join(a.strip() for a in answer if a.strip())))
        i += 1
    return cards


def main():
    cards = parse(QUIZ.read_text().splitlines())
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with OUT.open("w") as f:
        f.write("#separator:tab\n#html:true\n#tags column:3\n")
        for num, section, question, answer in cards:
            tag_match = ADR_TAG_RE.search(section)
            tags = f"ecs-web adr-{tag_match.group(1)}" if tag_match else "ecs-web"
            front = f"<b>Q{num}.</b> {md_to_html(question)}<br><br><i>{md_to_html(section)}</i>"
            back = md_to_html(answer)
            f.write(f"{front}\t{back}\t{tags}\n")
    print(f"Exported {len(cards)} cards to {OUT.relative_to(REPO_ROOT)}")
    if not cards:
        sys.exit(1)


if __name__ == "__main__":
    main()
