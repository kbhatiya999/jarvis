package com.kbhatiya999.jarvis.domain

/**
 * 145/40.136 (V1, ADR-046): One pure list of what this phone can do right now.
 * Zero dependencies (no Android, no JSON, no network, no model calls).
 * Every claim of state ("Listening", Voice settings, home line, trial card, spoken warnings)
 * reads [PhoneAbilities.evaluate] instead of reading settings directly.
 */
object PhoneAbilities {

    enum class NetworkKind {
        NONE,
        WIFI,
        METERED_WIFI,
        MOBILE,
        ;

        val unmeteredWifi: Boolean get() = this == WIFI
    }

    enum class ChosenListenMode(val label: String) {
        OFF("Off"),
        ACTIVE("Active"),
        ALWAYS("Always listening"),
    }

    sealed interface SpeechModelState {
        data object Missing : SpeechModelState
        data class Downloading(val progress: Float) : SpeechModelState {
            val percent: Int get() = (progress.coerceIn(0f, 1f) * 100f).toInt()
        }
        data object Ready : SpeechModelState
        data class DownloadFailed(val reason: String) : SpeechModelState
        data class LoadFailed(val reason: String) : SpeechModelState
    }

    enum class AbilityId {
        HEAR_NAME,
        SPEAK_ALOUD,
        REMIND,
        LOCKED_TRIAL,
    }

    enum class AbilityState {
        WORKS,
        NEEDS_FIX,
        CANT_ON_PHONE,
        BROKE,
    }

    enum class FixKind {
        NONE,
        ALLOW_MIC,
        ALLOW_NOTIFICATIONS,
        DOWNLOAD_MODEL,
        RETRY_MODEL,
        WAIT_FOR_DOWNLOAD,
        TURN_ON_LISTENING,
        START_LISTENING,
        TURN_OFF_PAYMENT,
        RAISE_VOLUME,
        OPEN_VOICE_SETTINGS,
    }

    data class AbilityStatus(
        val id: AbilityId,
        val state: AbilityState,
        val title: String,
        val why: String,
        val fixLabel: String?,
        val fix: FixKind,
        val offWithoutIt: String,
    ) {
        val works: Boolean get() = state == AbilityState.WORKS
    }

    data class FactsSnapshot(
        val speechModel: SpeechModelState,
        val listenerServiceAlive: Boolean,
        val listenerRecording: Boolean,
        val listenerStarting: Boolean = false,
        val listenerHeld: Boolean = false,
        val talkCapturing: Boolean = false,
        val listenerStartFailed: Boolean = false,
        val micPermission: Boolean,
        val notificationsPermission: Boolean,
        val chosenMode: ChosenListenMode,
        val alwaysNeedsName: Boolean = chosenMode == ChosenListenMode.ALWAYS,
        val paymentPause: Boolean,
        val network: NetworkKind,
        val mediaVolumeZero: Boolean,
        val ttsAvailable: Boolean = true,
        val aloudAtAll: Boolean = true,
        val quietHoursPaused: Boolean = false,
        val quietPauseReason: String? = null,
        val voiceQuietUntilActive: Boolean = false,
        val dndOn: Boolean = false,
        val inCall: Boolean = false,
    )

    data class Report(
        val snapshot: FactsSnapshot,
        val abilities: List<AbilityStatus>,
    ) {
        fun get(id: AbilityId): AbilityStatus = abilities.first { it.id == id }

        val hearName: AbilityStatus get() = get(AbilityId.HEAR_NAME)
        val speakAloud: AbilityStatus get() = get(AbilityId.SPEAK_ALOUD)
        val remind: AbilityStatus get() = get(AbilityId.REMIND)
        val lockedTrial: AbilityStatus get() = get(AbilityId.LOCKED_TRIAL)

        /**
         * "Listening" means the mic is live right now — either during an active talk ([FactsSnapshot.talkCapturing])
         * or because the wake listener service is alive, can hear, and is actually recording —
         * never merely that a setting says Active or Always listening.
         */
        val isListening: Boolean
            get() = !snapshot.paymentPause && (
                snapshot.talkCapturing || (
                    snapshot.chosenMode != ChosenListenMode.OFF &&
                        hearName.works &&
                        snapshot.listenerServiceAlive &&
                        snapshot.listenerRecording
                    )
                )

        /** Short header wording for the top of the home screen. */
        val headerText: String
            get() = when {
                isListening -> "● Listening"
                snapshot.paymentPause || snapshot.chosenMode == ChosenListenMode.OFF -> "Not listening"
                snapshot.speechModel is SpeechModelState.Downloading -> "Getting my hearing"
                snapshot.listenerHeld -> "Paused briefly"
                snapshot.listenerStarting -> "Starting…"
                hearName.works -> "Not listening for your name"
                else -> "Not listening"
            }

        /** True when the home screen should show the "I can't hear you yet" line and its one fix. */
        val showHomeHearBanner: Boolean
            get() = !snapshot.paymentPause &&
                snapshot.chosenMode != ChosenListenMode.OFF &&
                !hearName.works

        /** True when app open should start the speech model download on its own. */
        val shouldAutoDownloadModel: Boolean
            get() = !snapshot.paymentPause &&
                snapshot.chosenMode != ChosenListenMode.OFF &&
                snapshot.speechModel is SpeechModelState.Missing &&
                snapshot.network.unmeteredWifi

        /** Stable key for the current hearing failure cause, or null when nothing needs announcing. */
        fun hearFailureCauseKey(): String? {
            if (!showHomeHearBanner) return null
            if (snapshot.speechModel is SpeechModelState.Downloading) return null
            return when (val m = snapshot.speechModel) {
                is SpeechModelState.LoadFailed -> "model_load_failed"
                is SpeechModelState.DownloadFailed -> "model_download_failed:${m.reason}"
                is SpeechModelState.Missing -> "model_missing:${snapshot.network.unmeteredWifi}"
                else -> when (hearName.fix) {
                    FixKind.ALLOW_MIC -> "mic_missing"
                    FixKind.START_LISTENING -> when {
                        !snapshot.listenerServiceAlive && snapshot.listenerStartFailed -> "service_start_failed"
                        !snapshot.listenerServiceAlive -> "service_destroyed"
                        else -> "not_recording"
                    }
                    FixKind.OPEN_VOICE_SETTINGS -> "quiet_paused:${snapshot.quietPauseReason ?: ""}"
                    else -> hearName.fix.name
                }
            }
        }

        /** Spoken sentence for app open when it cannot hear, or null when nothing needs saying. */
        fun spokenAtOpenWhy(): String? {
            if (!showHomeHearBanner) return null
            if (snapshot.speechModel is SpeechModelState.Downloading) return null
            return "I can't hear you yet. ${hearName.why}"
        }

        /** Plain status line for Voice settings so the chosen mode is never confused with real hearing. */
        fun voiceModeStatusText(): String = when {
            snapshot.paymentPause -> "Stopped while paying."
            snapshot.chosenMode == ChosenListenMode.OFF ->
                if (snapshot.talkCapturing) "Listening during a talk. Wake mode is off." else "Off."
            isListening && hearName.works -> "Listening now."
            snapshot.talkCapturing -> "Listening during a talk. Can't hear its name yet: ${hearName.why}"
            snapshot.listenerHeld -> "Paused briefly while speaking or handing off."
            snapshot.listenerStarting -> "Starting listening…"
            hearName.works -> "Set to ${snapshot.chosenMode.label}. Not listening for your name; it hears you once you start a talk."
            else -> "Set to ${snapshot.chosenMode.label}, but can't hear yet: ${hearName.why}"
        }
    }

    const val SAY_GETTING_HEARING = "Getting my hearing."
    const val SAY_CAN_HEAR_NOW = "I can hear you now."
    const val SAY_CANT_HEAR_PREFIX = "I can't hear you yet."

    fun evaluate(s: FactsSnapshot): Report = Report(
        snapshot = s,
        abilities = listOf(
            evaluateHearName(s),
            evaluateSpeakAloud(s),
            evaluateRemind(s),
            evaluateLockedTrial(s),
        ),
    )

    private fun evaluateHearName(s: FactsSnapshot): AbilityStatus {
        val title = "Hear its name"
        val offWithoutIt = "You have to tap Talk to speak to me."
        fun status(state: AbilityState, why: String, fixLabel: String?, fix: FixKind) =
            AbilityStatus(AbilityId.HEAR_NAME, state, title, why, fixLabel, fix, offWithoutIt)

        return when {
            s.paymentPause -> status(
                AbilityState.NEEDS_FIX,
                "Stopped while paying.",
                "Start again",
                FixKind.TURN_OFF_PAYMENT,
            )
            s.chosenMode == ChosenListenMode.OFF -> status(
                AbilityState.NEEDS_FIX,
                "Listening is off.",
                "Turn on",
                FixKind.TURN_ON_LISTENING,
            )
            !s.micPermission -> status(
                AbilityState.NEEDS_FIX,
                "Microphone permission is off, so I can't hear you.",
                "Allow microphone",
                FixKind.ALLOW_MIC,
            )
            s.speechModel is SpeechModelState.LoadFailed -> status(
                AbilityState.BROKE,
                loadFailedWhy(s.speechModel.reason),
                "Download again",
                FixKind.RETRY_MODEL,
            )
            s.speechModel is SpeechModelState.Downloading -> status(
                AbilityState.NEEDS_FIX,
                "Getting my hearing (${s.speechModel.percent}%).",
                null,
                FixKind.WAIT_FOR_DOWNLOAD,
            )
            s.speechModel is SpeechModelState.DownloadFailed -> status(
                AbilityState.BROKE,
                downloadFailedWhy(s.speechModel.reason),
                "Try again",
                FixKind.RETRY_MODEL,
            )
            s.speechModel is SpeechModelState.Missing -> status(
                AbilityState.NEEDS_FIX,
                modelMissingWhy(s.network, forTrial = false),
                modelDownloadLabel(s.network),
                FixKind.DOWNLOAD_MODEL,
            )
            !s.listenerServiceAlive -> status(
                AbilityState.BROKE,
                if (s.listenerStartFailed) "The phone stopped listening from starting." else "Listening stopped.",
                "Start again",
                FixKind.START_LISTENING,
            )
            s.quietHoursPaused -> status(
                AbilityState.NEEDS_FIX,
                "Resting to save battery (${s.quietPauseReason ?: "quiet hours"}).",
                "Voice settings",
                FixKind.OPEN_VOICE_SETTINGS,
            )
            s.listenerHeld -> status(
                AbilityState.WORKS,
                "Paused briefly while speaking or handing off.",
                null,
                FixKind.NONE,
            )
            s.listenerStarting -> status(
                AbilityState.WORKS,
                "Starting listening…",
                null,
                FixKind.NONE,
            )
            s.alwaysNeedsName && !s.listenerRecording -> status(
                AbilityState.BROKE,
                "Listening is on, but the microphone isn't recording.",
                "Restart",
                FixKind.START_LISTENING,
            )
            !s.alwaysNeedsName -> status(
                AbilityState.WORKS,
                "It hears you once you start a talk.",
                null,
                FixKind.NONE,
            )
            else -> status(
                AbilityState.WORKS,
                "Listening for its name.",
                null,
                FixKind.NONE,
            )
        }
    }

    private fun evaluateSpeakAloud(s: FactsSnapshot): AbilityStatus {
        val title = "Speak aloud"
        val offWithoutIt = "Updates only show on screen."
        fun status(state: AbilityState, why: String, fixLabel: String?, fix: FixKind) =
            AbilityStatus(AbilityId.SPEAK_ALOUD, state, title, why, fixLabel, fix, offWithoutIt)

        return when {
            s.paymentPause -> status(
                AbilityState.NEEDS_FIX,
                "Stopped while paying.",
                "Start again",
                FixKind.TURN_OFF_PAYMENT,
            )
            !s.ttsAvailable -> status(
                AbilityState.CANT_ON_PHONE,
                "This phone has no voice ready to speak aloud.",
                null,
                FixKind.NONE,
            )
            s.inCall -> status(
                AbilityState.NEEDS_FIX,
                "You're on a call, so I'm staying quiet.",
                null,
                FixKind.NONE,
            )
            s.dndOn -> status(
                AbilityState.NEEDS_FIX,
                "Do Not Disturb is on, so I'm staying quiet.",
                null,
                FixKind.NONE,
            )
            s.voiceQuietUntilActive -> status(
                AbilityState.NEEDS_FIX,
                "Quiet mode is on, so I'm staying quiet.",
                null,
                FixKind.NONE,
            )
            !s.aloudAtAll -> status(
                AbilityState.NEEDS_FIX,
                "Speak aloud is set to notifications only.",
                "Voice settings",
                FixKind.OPEN_VOICE_SETTINGS,
            )
            s.mediaVolumeZero -> status(
                AbilityState.NEEDS_FIX,
                "Media volume is 0, so I'll vibrate and show messages instead.",
                "Turn up volume",
                FixKind.RAISE_VOLUME,
            )
            else -> status(
                AbilityState.WORKS,
                "Ready to speak aloud.",
                null,
                FixKind.NONE,
            )
        }
    }

    private fun evaluateRemind(s: FactsSnapshot): AbilityStatus {
        val title = "Remind you"
        val offWithoutIt = "Reminders can't pop up."
        fun status(state: AbilityState, why: String, fixLabel: String?, fix: FixKind) =
            AbilityStatus(AbilityId.REMIND, state, title, why, fixLabel, fix, offWithoutIt)

        return when {
            s.paymentPause -> status(
                AbilityState.NEEDS_FIX,
                "Stopped while paying.",
                "Start again",
                FixKind.TURN_OFF_PAYMENT,
            )
            !s.notificationsPermission -> status(
                AbilityState.NEEDS_FIX,
                "Notifications are off, so reminders can't show.",
                "Allow notifications",
                FixKind.ALLOW_NOTIFICATIONS,
            )
            else -> status(
                AbilityState.WORKS,
                "Ready to show reminders.",
                null,
                FixKind.NONE,
            )
        }
    }

    private fun evaluateLockedTrial(s: FactsSnapshot): AbilityStatus {
        val title = LockedVoiceTrial.ROW_TITLE
        val offWithoutIt = "You can't test speaking first while locked yet."
        fun status(state: AbilityState, why: String, fixLabel: String?, fix: FixKind) =
            AbilityStatus(AbilityId.LOCKED_TRIAL, state, title, why, fixLabel, fix, offWithoutIt)

        return when {
            s.paymentPause -> status(
                AbilityState.NEEDS_FIX,
                "Stopped while paying. Exit it first.",
                "Start again",
                FixKind.TURN_OFF_PAYMENT,
            )
            !s.micPermission -> status(
                AbilityState.NEEDS_FIX,
                "Microphone permission is off, so the trial can't listen.",
                "Allow microphone",
                FixKind.ALLOW_MIC,
            )
            !s.notificationsPermission -> status(
                AbilityState.NEEDS_FIX,
                "Notifications are off, so the trial can't stay running or tell you if it stops.",
                "Allow notifications",
                FixKind.ALLOW_NOTIFICATIONS,
            )
            s.speechModel is SpeechModelState.LoadFailed -> status(
                AbilityState.BROKE,
                loadFailedWhy(s.speechModel.reason),
                "Download again",
                FixKind.RETRY_MODEL,
            )
            s.speechModel is SpeechModelState.Downloading -> status(
                AbilityState.NEEDS_FIX,
                "Getting my hearing (${s.speechModel.percent}%). Wait for it to finish.",
                null,
                FixKind.WAIT_FOR_DOWNLOAD,
            )
            s.speechModel is SpeechModelState.DownloadFailed -> status(
                AbilityState.BROKE,
                downloadFailedWhy(s.speechModel.reason),
                "Try again",
                FixKind.RETRY_MODEL,
            )
            s.speechModel is SpeechModelState.Missing -> status(
                AbilityState.NEEDS_FIX,
                modelMissingWhy(s.network, forTrial = true),
                modelDownloadLabel(s.network),
                FixKind.DOWNLOAD_MODEL,
            )
            !s.ttsAvailable -> status(
                AbilityState.CANT_ON_PHONE,
                "This phone has no voice ready to speak the question.",
                null,
                FixKind.NONE,
            )
            s.mediaVolumeZero -> status(
                AbilityState.NEEDS_FIX,
                "Media volume is 0, so you won't hear the question.",
                "Turn up volume",
                FixKind.RAISE_VOLUME,
            )
            else -> status(
                AbilityState.WORKS,
                "Ready to run offline.",
                null,
                FixKind.NONE,
            )
        }
    }

    private fun modelMissingWhy(network: NetworkKind, forTrial: Boolean): String {
        val needed = if (forTrial) {
            "The trial needs the small speech file (about 40 MB)."
        } else {
            "I need the small speech file (about 40 MB) to hear my name."
        }
        return when (network) {
            NetworkKind.WIFI -> if (forTrial) "$needed Download it first." else "$needed I'll get it on Wi-Fi."
            NetworkKind.MOBILE -> "$needed You're on mobile data, so I didn't start."
            NetworkKind.METERED_WIFI -> "$needed This Wi-Fi is metered, so I didn't start."
            NetworkKind.NONE -> "$needed There's no internet right now."
        }
    }

    private fun modelDownloadLabel(network: NetworkKind): String = when (network) {
        NetworkKind.WIFI -> "Download"
        NetworkKind.MOBILE, NetworkKind.METERED_WIFI -> "Download (40 MB)"
        NetworkKind.NONE -> "Try again"
    }

    private fun loadFailedWhy(reason: String): String =
        if (reason.isBlank()) "The speech file failed to load." else "The speech file failed to load ($reason)."

    private fun downloadFailedWhy(reason: String): String =
        if (reason.isBlank()) "Couldn't get the speech file." else "Couldn't get the speech file ($reason)."
}
