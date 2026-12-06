#!/usr/bin/env bash
# Step: verify Gemini skill generation & PromptGoldenTest, and copy the Skill block to the
# macOS clipboard (when pbcopy is available) without mutating any tracked files.
set -euo pipefail
cd "$(dirname "$0")/.."

scripts/run.sh ./gradlew --no-daemon :shared:testDebugUnitTest --tests '*GeminiSkillTest' --tests '*PromptGoldenTest'

python3 -c '
import hashlib, re, shutil, subprocess
md = open("docs/archive/2026-12-05/v3/gemini-skill.md", encoding="utf-8").read()
m = re.search(r"````text\n(.*?)\n````", md, re.S) or re.search(r"```text\n(.*?)\n```", md, re.S)
assert m, "Skill text block not found in docs/archive/2026-12-05/v3/gemini-skill.md"
skill = m.group(1)
sha = hashlib.sha256(skill.encode("utf-8")).hexdigest()
print(f"Verified Skill block: chars={len(skill)} sha256={sha}")
if shutil.which("pbcopy"):
    subprocess.run(["pbcopy"], input=skill.encode("utf-8"), check=True)
    print("Copied Skill text to macOS clipboard")
'
