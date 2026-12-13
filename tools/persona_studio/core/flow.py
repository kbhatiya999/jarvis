"""Drive Google Flow in the person's own Chrome to make 9:16 clips (plan 77/1.8).

UNVERIFIED: the page selectors and the texts looked for below were written without opening Flow.

The person starts Chrome themselves, with its own profile folder and a debugging port on 127.0.0.1, signs in, opens a Flow
project and sets 9:16 and one output per prompt. This helper only types a prompt, presses the one create button and saves the
video that appears. It never types credentials, never presses anything in a dialog, never changes settings, and never retries
or rewords a refused prompt: it stops and says what the person has to do.
"""
from __future__ import annotations

import base64
import re
import subprocess
import time
from pathlib import Path
from urllib.parse import urlsplit

FLOW_URL = "https://labs.google/fx/tools/flow"
FLOW_HOST = "labs.google"
DEFAULT_PORT = 9222
GENERATION_TIMEOUT_S = 600
PROMPT_BOX = "textarea:visible, [contenteditable=true]:visible"
SUBMIT_NAME = re.compile(r"^\s*(arrow_forward\s*)?(create|generate)\s*$", re.I)
REFUSAL = re.compile(r"(violat\w+|against our polic\w+|usage polic\w+|prominent (people|person)|can[’']?t (generate|create)|"
                     r"couldn[’']?t (generate|create)|unable to generate|generation failed|failed generation)", re.I)
HUMAN_CHECK = re.compile(r"(unusual traffic|verify (that )?you(’|')?re (a )?human|verify you are (a )?human|not a robot)", re.I)
NO_CREDITS = re.compile(r"(not enough|insufficient|out of) (ai )?credits", re.I)

START_HELP = ('Start Chrome yourself with a separate profile, for example:\n'
              '  "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome" '
              '--user-data-dir="$HOME/chrome-flow-profile" --remote-debugging-port={port}\n'
              'then sign in, open a Flow project, set 9:16 and one output per prompt, and run this again.')


class FlowStop(RuntimeError):
    """The helper stops; the message says what the person must do."""


def check_chrome(port: int) -> None:
    """Only attach to a Chrome started with this port and its own non-default profile folder."""
    if not 1024 <= port <= 65535:
        raise FlowStop(f"Bad port {port}.")
    commands = subprocess.run(["ps", "-axww", "-o", "command="], capture_output=True, text=True, check=True).stdout.splitlines()
    flag = re.compile(rf"--remote-debugging-port={port}(?!\d)")
    mine = [c for c in commands if flag.search(c) and "--type=" not in c]
    if not mine:
        raise FlowStop(f"No Chrome is running with --remote-debugging-port={port}.\n" + START_HELP.format(port=port))
    for command in mine:
        profile = re.search(r"--user-data-dir=(.*?)(?= --|$)", command)
        folder = profile.group(1).strip().strip("\"'").rstrip("/") if profile else ""
        if not folder or folder.endswith(("Application Support/Google/Chrome", ".config/google-chrome")):
            raise FlowStop("That Chrome uses your everyday profile. Quit it.\n" + START_HELP.format(port=port))
        address = re.search(r"--remote-debugging-address=(\S+)", command)
        if address and address.group(1) != "127.0.0.1":
            raise FlowStop("That Chrome's debugging port is open beyond 127.0.0.1. Quit it.\n" + START_HELP.format(port=port))


def _body(page) -> str:
    return page.locator("body").inner_text(timeout=10_000)


def guard(page) -> None:
    """Stop on anything only the person may deal with."""
    host = urlsplit(page.url).hostname or ""
    if host.startswith("accounts.") or page.locator("input[type=password]:visible").count():
        raise FlowStop("Chrome shows a sign-in page. Sign in yourself, open your Flow project, then run again.")
    if host != FLOW_HOST:
        raise FlowStop(f"The Flow tab moved to {host!r}. Open your Flow project again, then run again.")
    challenge = "iframe[src*='recaptcha'][src*='bframe']:visible, iframe[src*='hcaptcha.com']:visible, iframe[title*='challenge' i]:visible"
    if page.locator(challenge).count() or HUMAN_CHECK.search(_body(page)):
        raise FlowStop("Chrome shows a human check (CAPTCHA). Deal with it yourself, then run again.")
    dialogs = page.locator("[role=dialog]:visible, [role=alertdialog]:visible")
    if dialogs.count():
        text = " ".join(dialogs.first.inner_text().split())[:300]
        raise FlowStop(f"Flow shows a dialog; the helper presses nothing in it. Read it, answer it yourself, then run again. It says: {text}")


def _one(locator, what: str):
    found = locator.count()
    if found != 1:
        raise FlowStop(f"Expected one {what} on the Flow page, found {found}. The page selectors (core/flow.py) are unverified; "
                       "make this clip by hand and import it (bruno/local).")
    return locator.first


def _videos(page) -> set[str]:
    return set(page.eval_on_selector_all("video", "els => els.map(v => v.currentSrc || v.src).filter(Boolean)"))


def _save(page, src: str, dest: Path) -> None:
    """The page reads its own video (works for blob: and same-origin URLs); else a plain request with the browser's session."""
    try:
        data = base64.b64decode(page.evaluate(
            """async src => { const r = await fetch(src); if (!r.ok) throw new Error(r.status);
               const url = await new Promise((ok, no) => { const f = new FileReader(); f.onload = () => ok(f.result);
                 f.onerror = no; r.blob().then(b => f.readAsDataURL(b), no); });
               return url.split(',')[1]; }""", src))
    except Exception as exc:
        if not src.startswith("https://"):
            raise FlowStop(f"The clip was made but could not be saved ({exc}). Download it in Flow and import it (bruno/local).") from exc
        response = page.context.request.get(src)
        if not response.ok:
            raise FlowStop(f"The clip was made but its download gave HTTP {response.status}. Download it in Flow and import it (bruno/local).")
        data = response.body()
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_bytes(data)


def _generate(page, prompt: str, dest: Path) -> None:
    guard(page)
    if "9:16" not in _body(page) and not page.locator("[aria-label*='9:16'], [aria-label*='portrait' i]").count():
        raise FlowStop("The Flow page does not show 9:16. Set the aspect ratio to 9:16 (one output per prompt), then run again.")
    box = _one(page.locator(PROMPT_BOX), "prompt box")
    box.fill(prompt)
    button = _one(page.get_by_role("button", name=SUBMIT_NAME), "create button")
    guard(page)
    before, refusals = _videos(page), len(REFUSAL.findall(_body(page)))
    button.click()  # spends credits
    end = time.monotonic() + GENERATION_TIMEOUT_S
    while time.monotonic() < end:
        page.wait_for_timeout(5_000)
        guard(page)
        text = _body(page)
        if NO_CREDITS.search(text):
            raise FlowStop("Flow says there are not enough credits. Check your plan yourself.")
        found = REFUSAL.findall(text)
        if len(found) > refusals:
            line = next((x.strip() for x in reversed(text.splitlines()) if REFUSAL.search(x)), "")
            raise FlowStop(f"Flow refused or failed this prompt: {line[:300]!r}. The helper does not reword or retry it.")
        new = _videos(page) - before
        if len(new) > 1:
            raise FlowStop("Several new videos appeared, so it is unclear which is this clip. Download the right one in Flow and import it.")
        if new:
            _save(page, new.pop(), dest)
            return
    raise FlowStop(f"No video after {GENERATION_TIMEOUT_S} s. Look in Flow before running again, or the credits are spent twice.")


def generate_clips(prompts: dict[str, str], out_dir: Path, port: int = DEFAULT_PORT, on_clip=None) -> dict[str, Path]:
    """One generation per purpose, saved as out_dir/<purpose>.mp4. SPENDS CREDITS: the caller must have the person's confirmation.

    A clip already saved for the same prompt is reused, not generated again. on_clip(purpose, path) runs after each clip.
    """
    from playwright.sync_api import Error as PlaywrightError, sync_playwright

    check_chrome(port)
    done: dict[str, Path] = {}
    try:
        with sync_playwright() as pw:
            browser = pw.chromium.connect_over_cdp(f"http://127.0.0.1:{port}")
            # leaving the block only disconnects; the person's Chrome stays open
            pages = [p for c in browser.contexts for p in c.pages if urlsplit(p.url).hostname == FLOW_HOST and "flow" in p.url]
            if not pages:
                raise FlowStop(f"No Flow tab is open. Open your project at {FLOW_URL} in that Chrome, then run again.")
            if len(pages) > 1:
                raise FlowStop("Several Flow tabs are open. Keep only the project to use.")
            for purpose, prompt in prompts.items():
                dest = Path(out_dir) / f"{purpose}.mp4"
                note = dest.with_suffix(".prompt.txt")
                if not (dest.is_file() and note.is_file() and note.read_text(encoding="utf-8") == prompt):
                    _generate(pages[0], prompt, dest)
                    note.write_text(prompt, encoding="utf-8")
                done[purpose] = dest
                if on_clip:
                    on_clip(purpose, dest)
    except FlowStop as stop:
        raise FlowStop(f"{stop} (clips finished before this: {', '.join(done) or 'none'})") from stop
    except PlaywrightError as exc:
        raise FlowStop(f"Chrome or the page did not respond as expected: {str(exc).splitlines()[0]} "
                       f"(clips finished before this: {', '.join(done) or 'none'})") from exc
    return done
