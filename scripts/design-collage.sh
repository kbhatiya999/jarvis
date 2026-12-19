#!/usr/bin/env bash
# Captures Jarvis screens from the owner's live phone over adb, crops out the status bar,
# writes full-resolution per-screen PNGs and big readable area sheets into docs/ui-design/live/<stamp>/,
# builds the dated overview collage docs/ui-design/live/<stamp>.png, and regenerates README.md newest-first.
# Usage:
#   bash scripts/design-collage.sh                 # capture all screens
#   bash scripts/design-collage.sh para            # capture only PARA pages
#   bash scripts/design-collage.sh today engage    # capture specific groups or screen slugs
#   bash scripts/design-collage.sh --list          # list available groups and screen slugs
set -euo pipefail
cd "$(dirname "$0")/.."

PKG="com.kbhatiya999.jarvis"
ACTIVITY=".MainActivity"
FIRST_WAIT_SEC="${FIRST_WAIT_SEC:-5}"
SETTLE_SEC="${SETTLE_SEC:-2}"

# route|label|group|slug
SCREENS=(
  # Living UI: Today/Calendar, Engage, Clarify/In-Tray, Reflect, PARA, Jarvis/Search
  "calendar:Day|Calendar · Day|today|calendar-day"
  "calendar:Week|Calendar · Week|today|calendar-week"
  "calendar:Month|Calendar · Month|today|calendar-month"
  "engage:Next|Engage · Next|engage|engage-next"
  "engage:Waiting|Engage · Waiting|engage|engage-waiting"
  "engage:Checklists|Engage · Checklists|engage|engage-checklists"
  "intray|In-Tray|clarify|intray"
  "gemini|Hand over (Sync)|clarify|gemini"
  "review|Weekly review|reflect|review"
  "projects|Projects|reflect|projects"
  "horizons|Horizons|reflect|horizons"
  "someday|Someday / Maybe|reflect|someday"
  "day-plan|Day plan|reflect|day-plan"
  "journal|Journal|reflect|journal"
  "para:Projects|PARA · Projects|para|para-projects"
  "para:Areas|PARA · Areas|para|para-areas"
  "para:Resources|PARA · Resources|para|para-resources"
  "para:Archive|PARA · Archive|para|para-archive"
  "chat|Jarvis · Coach|jarvis|chat"
  "search|Search|jarvis|search"
  # Settings & Setup
  "settings|Settings|settings|settings"
  "jarvis|Proactive|settings|jarvis"
  "coaching-limits|Coaching limits|settings|coaching-limits"
  "talking|Voice|settings|talking"
  "routine|Google Home wake|settings|routine"
  "privacy|Privacy|settings|privacy"
  "permissions|Permissions|settings|permissions"
  "appearance|Appearance|settings|appearance"
  "persona-plugins|Persona plugins|settings|persona-plugins"
  "models|Models|settings|models"
  "accounts|API keys|settings|accounts"
  "models-allowed|Allowed models|settings|models-allowed"
  "free-tiers|Free tiers|settings|free-tiers"
  "memory|Memory|settings|memory"
  "memory-login|Memory login|settings|memory-login"
  "memory-export|Export memory|settings|memory-export"
  "memory-convert|Convert memory|settings|memory-convert"
  "gemini-automation|Gemini automation|settings|gemini-automation"
  "gemini-connector|Gemini connector|settings|gemini-connector"
  "gemini-skill|Gemini skill|settings|gemini-skill"
  "google-account|Google accounts|settings|google-account"
  "advanced|Diagnostics|settings|advanced"
  "help|Help|settings|help"
  "glossary|Glossary|settings|glossary"
  "languages|Languages|settings|languages"
  "check|Self-check|settings|check"
  "logs|Logs|settings|logs"
  "calls|Usage|settings|calls"
  "setup|Setup|settings|setup"
  "essentials-edit|Every day settings|settings|essentials-edit"
)

print_list() {
  cat <<'EOF'
Usage:
  bash scripts/design-collage.sh [group|slug|route ...]

Groups:
  today (or calendar)      Calendar Day, Week, Month
  engage                   Next, Waiting, Checklists
  clarify (or in-tray)     In-Tray, Hand over (Sync)
  reflect                  Weekly review, Projects, Horizons, Someday, Day plan, Journal
  para                     PARA Projects, Areas, Resources, Archive
  jarvis (or jarvis-search) Coach, Search
  settings                 All Settings & Setup pages (use settings-home / proactive for single screens)

Screen slugs (routes):
EOF
  local entry route label group slug
  for entry in "${SCREENS[@]}"; do
    IFS='|' read -r route label group slug <<<"$entry"
    printf "  %-20s %-24s [%s] (%s)\n" "$slug" "$label" "$group" "$route"
  done
}

lowercase() {
  printf '%s' "$1" | tr '[:upper:]' '[:lower:]'
}

slugify() {
  lowercase "$1" | sed -E 's/[^a-z0-9]+/-/g; s/^-+//; s/-+$//'
}

SELECTED=()
add_unique() {
  local candidate="$1" existing
  for existing in "${SELECTED[@]+"${SELECTED[@]}"}"; do
    if [ "$existing" = "$candidate" ]; then
      return
    fi
  done
  SELECTED+=("$candidate")
}

add_group() {
  local want="$1" entry route label group slug found=0
  for entry in "${SCREENS[@]}"; do
    IFS='|' read -r route label group slug <<<"$entry"
    if [ "$group" = "$want" ]; then
      add_unique "$entry"
      found=1
    fi
  done
  [ "$found" -eq 1 ]
}

if [ "$#" -gt 0 ]; then
  case "$1" in
    -h|--help|--list)
      print_list
      exit 0
      ;;
  esac
  for arg in "$@"; do
    norm="$(lowercase "$arg")"
    norm_slug="$(slugify "$arg")"
    norm_no_num="$(printf '%s' "$norm_slug" | sed -E 's/^[0-9]+-//')"
    case "$norm" in
      today|calendar) add_group "today"; continue ;;
      engage) add_group "engage"; continue ;;
      clarify|in-tray|clarify-intray) add_group "clarify"; continue ;;
      reflect) add_group "reflect"; continue ;;
      para) add_group "para"; continue ;;
      jarvis|jarvis-search) add_group "jarvis"; continue ;;
      settings|settings-pages) add_group "settings"; continue ;;
      settings-home|settings-main) norm="settings" ;;
      proactive) norm="jarvis" ;;
    esac

    matched=0
    for entry in "${SCREENS[@]}"; do
      IFS='|' read -r route label group slug <<<"$entry"
      route_lc="$(lowercase "$route")"
      if [ "$norm" = "$route_lc" ] || [ "$norm_slug" = "$slug" ] || [ "$norm_no_num" = "$slug" ]; then
        add_unique "$entry"
        matched=1
      fi
    done

    if [ "$matched" -eq 0 ]; then
      # Allow ad-hoc --es open routes such as para:Folder:<id> when passed explicitly.
      if printf '%s' "$arg" | grep -q ':'; then
        custom_group="custom"
        case "$norm" in
          para:*|areas:*) custom_group="para" ;;
          calendar:*) custom_group="today" ;;
          engage:*|lists:*) custom_group="engage" ;;
          horizons:*) custom_group="reflect" ;;
        esac
        add_unique "${arg}|${arg}|${custom_group}|$(slugify "$arg")"
      else
        echo "Unknown screen or group: '$arg'. Run 'bash scripts/design-collage.sh --list' to see valid options." >&2
        exit 1
      fi
    fi
  done
  RUN_TAG=""
  if [ "$#" -eq 1 ]; then
    RUN_TAG="$(slugify "$1")"
  elif [ "$#" -eq 2 ]; then
    RUN_TAG="$(slugify "$1")-$(slugify "$2")"
  else
    RUN_TAG="$(slugify "$1")-plus-$(($# - 1))"
  fi
  RUN_TAG="${RUN_TAG:0:32}"
  RUN_TAG="${RUN_TAG%-}"
else
  SELECTED=("${SCREENS[@]}")
  RUN_TAG=""
fi

if [ "${#SELECTED[@]}" -eq 0 ]; then
  echo "No screens selected." >&2
  exit 1
fi

if [ -n "${ANDROID_HOME:-}" ] && [ -x "$ANDROID_HOME/platform-tools/adb" ]; then
  ADB="$ANDROID_HOME/platform-tools/adb"
elif command -v adb >/dev/null 2>&1; then
  ADB="$(command -v adb)"
else
  echo "adb not found. Set ANDROID_HOME or install Android platform-tools." >&2
  exit 1
fi

command -v python3 >/dev/null 2>&1 || { echo "python3 not found." >&2; exit 1; }
python3 -c 'import PIL' 2>/dev/null || { echo "Pillow (PIL) is required for python3." >&2; exit 1; }

if [ -z "${ANDROID_SERIAL:-}" ]; then
  for d in $("$ADB" devices | awk 'NR>1 && $2=="device" {print $1}'); do
    if "$ADB" -s "$d" shell pm path "$PKG" >/dev/null 2>&1; then
      ANDROID_SERIAL="$d"
      break
    fi
  done
fi
[ -n "${ANDROID_SERIAL:-}" ] || { echo "No connected phone with $PKG installed. Connect via USB or run: mise run tilt:phone-connect" >&2; exit 1; }
export ANDROID_SERIAL

TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/jarvis-collage.XXXXXX")"
REMOTE_SHOT="/sdcard/jarvis_design_collage_tmp.png"
cleanup() {
  rm -rf "$TMP_DIR"
  "$ADB" -s "$ANDROID_SERIAL" shell rm -f "$REMOTE_SHOT" >/dev/null 2>&1 || true
}
trap cleanup EXIT

check_phone_ready() {
  local power call_states
  power="$("$ADB" -s "$ANDROID_SERIAL" shell dumpsys power | tr -d '\r' || true)"
  if grep -q 'mWakefulness=' <<<"$power"; then
    if ! grep -q 'mWakefulness=Awake' <<<"$power"; then
      echo "Safety stop: phone screen is not awake (wake and unlock it first)." >&2
      exit 1
    fi
  elif ! grep -q 'Display Power: state=ON' <<<"$power"; then
    echo "Safety stop: phone display is not ON (wake and unlock it first)." >&2
    exit 1
  fi

  call_states="$("$ADB" -s "$ANDROID_SERIAL" shell dumpsys telephony.registry | tr -d '\r' | grep -oE 'mCallState=[0-9]+' || true)"
  if [ -z "$call_states" ] || grep -qv '^mCallState=0$' <<<"$call_states"; then
    echo "Safety stop: phone call active or unknown call state (${call_states:-none})." >&2
    exit 1
  fi
}

check_safety() {
  check_phone_ready
  local resumed
  resumed="$("$ADB" -s "$ANDROID_SERIAL" shell dumpsys activity activities | tr -d '\r' | grep 'topResumedActivity' || true)"
  if ! grep -qE 'com\.kbhatiya999\.jarvis/.*MainActivity' <<<"$resumed"; then
    echo "Safety stop: topResumedActivity is not $PKG/$ACTIVITY (${resumed:-none})." >&2
    exit 1
  fi
}

detect_status_bar_px() {
  local win h density
  win="$("$ADB" -s "$ANDROID_SERIAL" shell dumpsys window | tr -d '\r' || true)"
  h="$(python3 -c '
import re, sys
txt = sys.stdin.read()
m = re.search(r"type=statusBars[^\n]*frame=\[0,0\]\[\d+,(\d+)\]", txt)
if not m:
    m = re.search(r"Window\{[^\n]*StatusBar[^\n]*\}[\s\S]{0,800}?mFrame=\[0,0\]\[\d+,(\d+)\]", txt)
if m:
    print(m.group(1))
' <<<"$win" || true)"
  if [ -n "$h" ] && [ "$h" -gt 0 ] 2>/dev/null; then
    echo "$h"
    return
  fi
  density="$("$ADB" -s "$ANDROID_SERIAL" shell wm density | tr -d '\r' | awk '/Physical density:|Override density:/ {d=$NF} END {print d+0}' || true)"
  if [ -n "$density" ] && [ "$density" -gt 0 ] 2>/dev/null; then
    python3 -c "print(max(48, round(48 * $density / 160)))"
    return
  fi
  echo "0"
}

check_phone_ready
STATUS_BAR_PX="$(detect_status_bar_px)"
MANIFEST="$TMP_DIR/manifest.tsv"
: > "$MANIFEST"

DEVICE_MODEL="$("$ADB" -s "$ANDROID_SERIAL" shell getprop ro.product.model | tr -d '\r' || echo 'Android')"
echo "Phone: $DEVICE_MODEL ($ANDROID_SERIAL), status bar crop: ${STATUS_BAR_PX}px, capturing ${#SELECTED[@]} screens"

idx=0
for entry in "${SELECTED[@]}"; do
  IFS='|' read -r route label group slug <<<"$entry"
  idx=$((idx + 1))
  printf "[%2d/%d] %-24s (%s)\n" "$idx" "${#SELECTED[@]}" "$label" "$route"

  "$ADB" -s "$ANDROID_SERIAL" shell am start -n "$PKG/$ACTIVITY" --es open "$route" >/dev/null
  if [ "$idx" -eq 1 ]; then
    sleep "$FIRST_WAIT_SEC"
  else
    sleep "$SETTLE_SEC"
  fi

  check_safety

  local_png="$TMP_DIR/$(printf '%03d' "$idx").png"
  # screencap -p to a file on /sdcard avoids multiple-display warning text corrupting the stdout PNG stream.
  "$ADB" -s "$ANDROID_SERIAL" shell screencap -p "$REMOTE_SHOT" >/dev/null
  "$ADB" -s "$ANDROID_SERIAL" pull "$REMOTE_SHOT" "$local_png" >/dev/null
  "$ADB" -s "$ANDROID_SERIAL" shell rm -f "$REMOTE_SHOT" >/dev/null

  printf "%s\t%s\t%s\t%s\t%s\n" "$local_png" "$route" "$label" "$group" "$slug" >> "$MANIFEST"
done

STAMP="$(date +%Y-%m-%d-%H%M)"
DATE_HUMAN="$(date '+%Y-%m-%d %H:%M')"
GIT_SHORT="$(git rev-parse --short HEAD 2>/dev/null || echo 'no-git')"
if [ "$GIT_SHORT" != "no-git" ] && [ -n "$(git status --porcelain 2>/dev/null || true)" ]; then
  GIT_SHORT="${GIT_SHORT}+dirty"
fi

OUT_DIR="docs/ui-design/live"
BASE_NAME="$STAMP"
if [ -n "$RUN_TAG" ]; then
  BASE_NAME="${STAMP}-${RUN_TAG}"
fi
if [ -e "$OUT_DIR/$BASE_NAME.png" ] || [ -e "$OUT_DIR/$BASE_NAME" ]; then
  SEC="$(date +%S)"
  if [ -n "$RUN_TAG" ]; then
    BASE_NAME="${STAMP}-${SEC}-${RUN_TAG}"
  else
    BASE_NAME="${STAMP}-${SEC}"
  fi
fi
OUT_PNG="$OUT_DIR/$BASE_NAME.png"
OUT_FOLDER="$OUT_DIR/$BASE_NAME"

python3 scripts/design-collage.py "$MANIFEST" "$OUT_PNG" \
  --folder "$OUT_FOLDER" \
  --crop-top "$STATUS_BAR_PX" \
  --date "$DATE_HUMAN" \
  --commit "$GIT_SHORT" \
  --device "$DEVICE_MODEL" \
  --readme "$OUT_DIR/README.md"

echo "Overview saved: $OUT_PNG"
echo "Review sheets: $OUT_FOLDER/sheets/   One image per screen: $OUT_FOLDER/screens/"
echo "Index updated: $OUT_DIR/README.md"
