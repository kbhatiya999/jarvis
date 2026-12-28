load('ext://uibutton', 'cmd_button', 'text_input', 'choice_input')

# Multi-pipeline Jarvis workflow in Tilt (http://localhost:10897).
#
# Pipelines (top-down 00-run-* -> 01-..09-):
#   verify           Skill verification, Android lint, shared unit tests, iOS KMP check, signed APK
#   android-dev      Shared tests, signed APK build, phone connect, in-place Pixel install, logs
#   android-emu      Shared tests, signed APK build, emulator boot, isolated emulator install, logs
#   android-release  Release preflight, lint, tests, iOS KMP check, signed APK, Android GitHub release
#   ios-release      Gated iOS release flow (on hold per AGENTS.md)
#
# Safeguards:
#   - Every step uses auto_init=False, trigger_mode=TRIGGER_MODE_MANUAL, allow_parallel=True.
#   - Hard resource_deps protect only irreversible publish steps (09-android-publish, 09-ios-publish).
#   - Release/publish/secrets/CI actions require explicit "yes" confirmation via cmd_button or CLI --yes.
#   - fnox secrets stay strictly inside child shell scripts (never read in Starlark or echoed to logs).


def logged(name, cmd):
    return 'set -o pipefail; mkdir -p .tilt-inputs/logs; (%s) 2>&1 | tee .tilt-inputs/logs/%s.log' % (cmd, name)


def step(name, cmd, labels, links=[], deps=[], resource_deps=[]):
    local_resource(
        name,
        cmd=logged(name, cmd),
        labels=labels,
        links=links,
        deps=deps,
        resource_deps=resource_deps,
        trigger_mode=TRIGGER_MODE_MANUAL,
        auto_init=False,
        allow_parallel=True,
    )


def task_step(name, task, labels, links=[], deps=[], resource_deps=[]):
    step(name, 'mise run -q %s' % task, labels, links=links, deps=deps, resource_deps=resource_deps)


def pipeline(name, mode, steps, token=''):
    res = '00-run-' + name
    args = mode + ((' ' + token) if token else '') + ' ' + ' '.join(steps)
    local_resource(
        res,
        cmd=logged(res, 'TILT_PIPELINE=1 scripts/tilt-pipeline.sh ' + args),
        labels=[name, 'pipelines'],
        trigger_mode=TRIGGER_MODE_MANUAL,
        auto_init=False,
        allow_parallel=True,
    )


def confirm_button(name, resource, icon_name, text, token, with_version=False):
    inputs = []
    set_inputs = ''
    if with_version:
        inputs.extend([
            text_input('VERSION', label='Version (x.y.z)', placeholder='empty = next patch'),
            text_input('LOG_LEVEL', label='Log level (error/warn/info/debug)', placeholder='empty = info'),
        ])
        set_inputs = 'scripts/tilt-input.sh version "${VERSION:-}" && scripts/tilt-input.sh log-level "${LOG_LEVEL:-}" && '
    inputs.append(text_input('CONFIRM', label='Type "yes" to confirm', placeholder='yes'))
    cmd_button(
        name=name,
        resource=resource,
        icon_name=icon_name,
        text=text,
        argv=[
            'sh', '-c',
            '[ "${CONFIRM:-}" = "yes" ] || { echo \'Refused: type "yes" in CONFIRM to proceed.\' >&2; exit 1; }; ' +
            set_inputs +
            'scripts/tilt-confirm.sh grant %s && tilt trigger %s' % (token, resource),
        ],
        inputs=inputs,
    )


# ---- pipeline orchestrators (00-run-* at top of each pipeline tab + in 'pipelines')
pipeline('verify', 'dev', ['01-skill-verify', '02-lint', '03-test', '04-ios-kmp-compile', '05-android-build'])
pipeline('android-dev', 'dev', ['03-test', '05-android-build', '06-phone-connect', '07-phone-install'])
pipeline('android-emu', 'dev', ['03-test', '05-android-build', '06-emu-boot', '07-emu-install'])
pipeline('android-release', 'release', ['01-release-check', '02-lint', '03-test', '04-ios-kmp-compile', '05-android-build', '09-android-publish'], token='android-release')
pipeline('android-release-unchecked', 'release', ['01-release-check', '05-android-build', '09-android-publish-unchecked'], token='android-release')
pipeline('ios-release', 'release', ['01-release-check', '03-test', '04-ios-kmp-compile', '05-ios-ipa', '09-ios-publish'], token='ios-release')

# ---- shared pipeline steps (multi-label: run once, green across linked pipelines)
task_step('01-skill-verify', 'skill:verify', ['verify'])
task_step('01-release-check', 'release:check', ['android-release', 'android-release-unchecked', 'ios-release'])
task_step('02-lint', 'lint', ['verify', 'android-release'], deps=['app/src', 'shared/src', 'freellm/src', 'domain/src', 'core-persona/src', 'core-memory/src', 'core-coach/src', 'adapter-neo4j/src', 'core-voice/src'])
task_step('03-test', 'test', ['verify', 'android-dev', 'android-emu', 'android-release', 'ios-release'], deps=['shared/src', 'freellm/src', 'domain/src', 'core-persona/src', 'core-memory/src', 'core-coach/src', 'adapter-neo4j/src', 'core-voice/src'])
task_step('04-ios-kmp-compile', 'ios:kmp', ['verify', 'android-release', 'ios-release'], deps=['shared/src', 'domain/src', 'core-persona/src', 'core-memory/src', 'core-coach/src', 'adapter-neo4j/src', 'core-voice/src'])
task_step('05-android-build', 'build', ['verify', 'android-dev', 'android-emu', 'android-release', 'android-release-unchecked'])

# ---- platform-specific build, device & gated publish steps
task_step('05-ios-ipa', 'ios:build', ['ios-release'])
task_step('05-ios-sim', 'ios:sim', ['ios'])
task_step('06-phone-connect', 'phone:connect', ['android-dev', 'phone'])
task_step('06-emu-boot', 'emu:boot', ['android-emu'])
task_step('07-phone-install', 'install:apk', ['android-dev', 'phone'])
task_step('07-emu-install', 'emu:install', ['android-emu'])
task_step('07-emu-uninstall', 'emu:uninstall', ['android-emu'])
task_step('08-phone-logs', 'phone:logs', ['android-dev', 'phone'])
task_step('08-emu-logs', 'emu:logs', ['android-emu'])

task_step(
    '09-android-publish', 'release:publish-android', ['android-release'],
    resource_deps=['01-release-check', '02-lint', '03-test', '04-ios-kmp-compile', '05-android-build'],
)
# skips lint, tests and the iOS check; release-check and the private-media guard still run
task_step(
    '09-android-publish-unchecked', 'release:publish-android', ['android-release-unchecked'],
    resource_deps=['01-release-check', '05-android-build'],
)
task_step(
    '09-ios-publish', 'release:publish-ios', ['ios-release'],
    resource_deps=['01-release-check', '03-test', '04-ios-kmp-compile', '05-ios-ipa'],
)

# ---- supporting tools & services
task_step('setup-android', 'setup', ['setup'])
task_step('env-check', 'env:check', ['setup'])
task_step('keystore-gen', 'keystore:gen', ['setup'])
task_step('secrets-push', 'secrets:push', ['setup'])

task_step('compile', 'compile', ['android-dev'])  # 145/40.122 quick compile, no APK
task_step('compile-tests', 'compile:tests', ['verify'])  # compiles test sources, runs none
task_step('eval', 'eval', ['verify'])  # live mind eval (standalone; excluded from 00-run-verify)
task_step('skill-write', 'skill:write', ['verify'])  # rewrites the generated skill document
task_step('rules-check', 'rules-check', ['verify'], deps=['rules-check/src', 'core-coach/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory', 'domain/src/commonMain/kotlin/com/kbhatiya999/jarvis/domain/HardRules.kt'])  # throwaway local Neo4j rule cases (standalone)
task_step('voice-trial', 'voice-trial', ['verify'])  # design trial on free models (standalone)

task_step('devices', 'devices', ['phone'])
task_step('phone-pair', 'phone:pair', ['phone'])

task_step('build-ci', 'build:ci', ['ci'])
task_step('release-ci', 'release:ci', ['ci'])

# 147/1.5 Long-running services sit under the label `services` and start with Tilt. Turn one off or on live with the toggle
# next to its name in the Tilt sidebar (Tilt's own enable/disable), or `tilt disable <name>` / `tilt enable <name>`.

local_resource(
    'gollum',
    serve_cmd=logged('gollum', 'mise run -q gollum:serve'),
    labels=['services'],
    links=[link('http://localhost:4567', 'Gollum')],
    trigger_mode=TRIGGER_MODE_MANUAL,
    auto_init=True,
)

# 147/1.11 docs/runbook.md with a Run button on each command and a terminal beside each part (opsdash, installed by mise)
local_resource(
    'runbook',
    serve_cmd=logged('runbook', 'mise run -q runbook:serve'),
    labels=['services'],
    links=[link('http://127.0.0.1:7778', 'Runbook')],
    trigger_mode=TRIGGER_MODE_MANUAL,
    auto_init=True,
)

local_resource(
    'studio',
    serve_cmd=logged('studio', 'mise run -q studio:serve'),
    serve_env={'STUDIO_VIA_TILT': '1'},
    labels=['services'],
    links=[link('http://127.0.0.1:7860', 'Persona Studio')],
    trigger_mode=TRIGGER_MODE_MANUAL,
    auto_init=True,
)
task_step('studio-beta', 'studio:beta', ['persona'])
# 146/1.13 live link switch on the studio-beta page (http://localhost:10897/r/studio-beta/overview): pick on or off, press Set
cmd_button(
    name='studio-live',
    resource='studio-beta',
    icon_name='public',
    text='Set',
    argv=['sh', '-c', 'scripts/service-set.sh live "${LIVE:-}"'],
    inputs=[choice_input('LIVE', label='Live public link (restarts the beta workshop)', choices=['off', 'on'])],
)

# 147/1.6 on/off dropdown beside each service (pick a value, press the button)
cmd_button(
    name='runbook-power',
    resource='runbook',
    icon_name='power_settings_new',
    text='Set',
    argv=['sh', '-c', 'scripts/service-set.sh runbook "${STATE:-}"'],
    inputs=[choice_input('STATE', label='Runbook', choices=['on', 'off'])],
)
cmd_button(
    name='gollum-power',
    resource='gollum',
    icon_name='power_settings_new',
    text='Set',
    argv=['sh', '-c', 'scripts/service-set.sh gollum "${STATE:-}"'],
    inputs=[choice_input('STATE', label='Notes wiki', choices=['on', 'off'])],
)
cmd_button(
    name='studio-power',
    resource='studio',
    icon_name='power_settings_new',
    text='Set',
    argv=['sh', '-c', 'scripts/service-set.sh studio "${STATE:-}"'],
    inputs=[choice_input('STATE', label='Studio (beta-network = on your Wi-Fi, password)', choices=['owner', 'beta', 'beta-network', 'off'])],
)
task_step('studio-test', 'studio:test', ['persona'])
task_step('studio-validate', 'studio:validate', ['persona'])
task_step('studio-distill', 'studio:distill', ['persona'])
task_step('studio-voice-dataset', 'studio:voice-dataset', ['persona'])
task_step('studio-voice-base', 'studio:voice-base', ['persona'])
task_step('studio-voice-train', 'studio:voice-train', ['persona'])
task_step('studio-tts-say', 'studio:tts-say', ['persona'])
task_step('studio-tts-fetch', 'studio:tts-fetch', ['persona'])
task_step('studio-clean-reference', 'studio:clean-reference', ['persona'])
task_step('studio-dereverb-reference', 'studio:dereverb-reference', ['persona'])
task_step('studio-transcribe-reference', 'studio:transcribe-reference', ['persona'])
task_step('studio-audio-audition', 'studio:audio-audition', ['persona'])
task_step('studio-audio-small-status', 'studio:audio-small-status', ['persona'])
task_step('studio-reference-build', 'studio:reference-build', ['persona'])
task_step('studio-audio-autotune', 'studio:audio-autotune', ['persona'])
task_step('studio-audio-prepare-phone', 'studio:audio-prepare-phone', ['persona'])
task_step('studio-voice-phone-push', 'studio:voice-phone-push', ['persona'])
task_step('studio-voice-export', 'studio:voice-export', ['persona'])
task_step('studio-voice-phone', 'studio:voice-phone', ['persona'])
task_step('studio-voice-rvc', 'studio:voice-rvc', ['persona'])
task_step('studio-voice-rvc-push', 'studio:voice-rvc-push', ['persona'])
task_step('studio-pack', 'studio:pack', ['persona'])

# ---- confirmation & input buttons
confirm_button('release-android-go', '00-run-android-release', 'rocket_launch', 'Release Android (confirm)', 'android-release', with_version=True)
confirm_button('publish-android-confirm', '09-android-publish', 'publish', 'Confirm Android publish', 'publish')
confirm_button('release-ios-go', '00-run-ios-release', 'rocket_launch', 'Release iOS (confirm)', 'ios-release', with_version=True)
confirm_button('publish-ios-confirm', '09-ios-publish', 'publish', 'Confirm iOS publish', 'publish')
confirm_button('release-ci-confirm', 'release-ci', 'cloud_upload', 'Release on GitHub (confirm)', 'release-ci', with_version=True)
confirm_button('secrets-push-confirm', 'secrets-push', 'key', 'Confirm secrets push', 'secrets-push')

cmd_button(
    name='pair-with-code',
    resource='phone-pair',
    icon_name='link',
    text='Pair',
    argv=['sh', '-c', 'scripts/tilt-input.sh pair-address "${ADDRESS:-}" && scripts/tilt-input.sh pair-code "${CODE:-}" && tilt trigger phone-pair'],
    inputs=[
        text_input('ADDRESS', label='IP:port (pairing dialog)', placeholder='192.168.1.23:37115'),
        text_input('CODE', label='Pairing code', placeholder='123456'),
    ],
)
