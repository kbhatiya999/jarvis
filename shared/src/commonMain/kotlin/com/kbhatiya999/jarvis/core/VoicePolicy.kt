package com.kbhatiya999.jarvis.core

import com.kbhatiya999.jarvis.domain.PrivacyPolicy

/**
 * 116/1.1 One pure speaking policy in commonMain.
 *
 * Callers pass a [VoiceRequest] and a [VoiceContext] snapshot built by the platform adapter.
 * An ordered list of small rules returns the first matching [VoiceDecision] with its reason.
 * No Android APIs, no Memory/Ledger types, no DSL or registry.
 */
enum class VoiceKind {
    /** Something the person asked for directly by tapping (e.g. "Hear it"). */
    TAPPED,
    /** Short status chimes (wake, already awake, sleep). */
    CHIME,
    /** A talk Jarvis started on its own (wake, morning check-in, attention pitch). */
    PROACTIVE_TALK,
    /** A timed reminder alarm. */
    TIMED_REMINDER,
    /** 145/40.137 Coach-spoken timed reminder turn (even when locked, offline listen). */
    COACH_REMINDER,
    /** A reply or follow-up the person asked for (not proactive). */
    AGENT_REPLY,
    /** An app-opened prompt when pending messages are waiting. */
    APP_OPENED,
    /** An incoming message relayed from another Jarvis. */
    INCOMING_MESSAGE,
    /** Planning check for AndroidProactive.senses() / sensesForCard(). */
    SENSE_CHECK,
    /** Automatic sound for ReminderCard when it appears over other apps. */
    CARD_SOUND,
    /** Silent Accessibility-off heads-up notification. */
    A11Y_HEADS_UP,
}

data class VoiceRequest(
    val kind: VoiceKind,
    val isPrivate: Boolean = false,
    val voiceOk: Boolean = true,
    val ignoreCooldown: Boolean = false,
    val needActive: Boolean = true,
    val text: String = "",
)

/** Snapshot of the phone's signals and the person's speaking choices. */
data class VoiceContext(
    val paymentMode: Boolean = false,
    val hasApiKey: Boolean = true,
    val quietUntilActive: Boolean = false,
    val activeRunning: Boolean = true,
    val aloudAtAll: Boolean = true,
    val speakerOk: Boolean = true,
    val speakWhenLocked: Boolean = false,
    val speakOnCalls: Boolean = false,
    val privateAloud: String = ActiveMode.PRIVATE_HEADPHONES,
    val quietHoursNow: Boolean = false,
    val cooldownOk: Boolean = true,
    val chimesEnabled: Boolean = true,
    val ringing: Boolean = false,
    val inCall: Boolean = false,
    val dnd: Boolean = false,
    val silentRinger: Boolean = false,
    val notOnRing: Boolean = false,
    val mediaPlaying: Boolean = false,
    val screenOn: Boolean = true,
    val locked: Boolean = false,
    val headphones: Boolean = false,
    val dialerOpen: Boolean = false,
    val coachSpeaksFirst: Boolean = false,
    val micPermission: Boolean = true,
    val speechModelReady: Boolean = true,
    val mediaVolumeZero: Boolean = false,
    val coachServiceRunning: Boolean = true,
)

sealed interface VoiceDecision {
    val reason: String

    data class Allow(override val reason: String) : VoiceDecision
    data class Notify(override val reason: String) : VoiceDecision
    data class Silent(override val reason: String) : VoiceDecision

    val allowed: Boolean get() = this is Allow
}

private typealias VoiceRule = (VoiceRequest, VoiceContext) -> VoiceDecision?

object VoicePolicy {
    /**
     * Pure privacy check (T14):
     * - Amounts and health topics are never repeated aloud (even on headphones).
     * - Anything private, or about money, health, or family, is not said aloud without headphones.
     * - "never" always blocks private items, even on headphones.
     */
    fun privateVoiceOk(isPrivate: Boolean, privateAloud: String, headphones: Boolean, text: String = ""): Boolean {
        if (!PrivacyPolicy.canSpeakAloud(isPrivate, headphones, text)) return false
        val sensitive = isPrivate || PrivacyPolicy.isSensitiveTopic(text)
        return !sensitive || when (privateAloud) {
            ActiveMode.PRIVATE_NEVER -> false
            ActiveMode.PRIVATE_HEADPHONES -> headphones
            else -> headphones
        }
    }

    /** True when the 86/2.1 "ask first" rule holds this request back to a notification. */
    fun isAskFirst(kind: VoiceKind): Boolean =
        kind == VoiceKind.PROACTIVE_TALK || kind == VoiceKind.TIMED_REMINDER

    private val rules: List<VoiceRule> = listOf(
        ::rulePaymentMode,
        ::ruleTapped,
        ::ruleA11yHeadsUp,
        ::ruleChime,
        ::ruleCoachReminder,
        ::ruleAskFirst,
        ::rulePrivate,
        ::ruleNeedActive,
        ::ruleNoApiKey,
        ::ruleQuietMode,
        ::ruleAloudAtAll,
        ::ruleRingingOrCall,
        ::ruleDnd,
        ::ruleRingerSilentOrMedia,
        ::ruleLocked,
        ::ruleHeadphonesOnly,
        ::ruleDialer,
        ::ruleQuietHoursAndCooldown,
    )

    fun decide(request: VoiceRequest, context: VoiceContext): VoiceDecision {
        for (rule in rules) {
            rule(request, context)?.let { return it }
        }
        return VoiceDecision.Allow("allowed")
    }

    private fun rulePaymentMode(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? =
        if (ctx.paymentMode) VoiceDecision.Silent("stopped while paying") else null

    private fun ruleTapped(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? =
        if (req.kind == VoiceKind.TAPPED) VoiceDecision.Allow("requested by tap") else null

    private fun ruleA11yHeadsUp(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? {
        if (req.kind != VoiceKind.A11Y_HEADS_UP) return null
        return when {
            !ctx.screenOn || ctx.locked -> VoiceDecision.Silent("screen is off or locked")
            ctx.quietHoursNow -> VoiceDecision.Silent("quiet hours")
            ctx.dnd -> VoiceDecision.Silent("Do Not Disturb is on")
            else -> VoiceDecision.Allow("heads-up allowed")
        }
    }

    private fun ruleChime(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? {
        if (req.kind != VoiceKind.CHIME) return null
        return when {
            !ctx.chimesEnabled -> VoiceDecision.Silent("chimes are off")
            ctx.quietUntilActive -> VoiceDecision.Silent("you asked for quiet")
            else -> VoiceDecision.Allow("chime allowed")
        }
    }

    private fun ruleCoachReminder(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? {
        if (req.kind != VoiceKind.COACH_REMINDER) return null
        return when {
            !ctx.coachSpeaksFirst -> VoiceDecision.Notify("coach speaks first is off")
            ctx.quietUntilActive -> VoiceDecision.Notify("you asked for quiet")
            !ctx.aloudAtAll -> VoiceDecision.Notify("Speak aloud is set to Notifications only")
            req.isPrivate && ctx.privateAloud == ActiveMode.PRIVATE_NEVER ->
                VoiceDecision.Notify("private reminders are never spoken aloud")
            ctx.ringing -> VoiceDecision.Notify("the phone is ringing")
            ctx.inCall -> VoiceDecision.Notify("on a call")
            ctx.dnd -> VoiceDecision.Notify("Do Not Disturb is on")
            ctx.notOnRing -> VoiceDecision.Notify("the phone is on silent or vibrate")
            ctx.quietHoursNow -> VoiceDecision.Notify("quiet hours")
            !ctx.micPermission -> VoiceDecision.Notify("microphone permission is off")
            !ctx.speechModelReady && !ctx.hasApiKey ->
                VoiceDecision.Notify("neither live voice key nor offline speech model is ready")
            ctx.mediaVolumeZero -> VoiceDecision.Notify("media volume is 0")
            !ctx.coachServiceRunning -> VoiceDecision.Notify("coach service is not running")
            else -> VoiceDecision.Allow("coach may speak")
        }
    }

    private fun ruleAskFirst(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? =
        if (isAskFirst(req.kind)) VoiceDecision.Notify("ask first: arrives as a notification") else null

    private fun rulePrivate(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? {
        if (req.kind != VoiceKind.PROACTIVE_TALK && req.kind != VoiceKind.AGENT_REPLY && req.kind != VoiceKind.TIMED_REMINDER) return null
        return if (!req.voiceOk || !privateVoiceOk(req.isPrivate, ctx.privateAloud, ctx.headphones, req.text)) {
            VoiceDecision.Notify("private, with the person's rule for private things")
        } else {
            null
        }
    }

    private fun ruleNeedActive(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? =
        if (req.kind == VoiceKind.SENSE_CHECK && req.needActive && !ctx.activeRunning) {
            VoiceDecision.Notify("active mode is off")
        } else {
            null
        }

    private fun ruleNoApiKey(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? {
        val needsKey = req.kind == VoiceKind.AGENT_REPLY ||
            req.kind == VoiceKind.APP_OPENED ||
            req.kind == VoiceKind.INCOMING_MESSAGE
        return if (needsKey && !ctx.hasApiKey) VoiceDecision.Notify("no API key") else null
    }

    private fun ruleQuietMode(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? =
        if (ctx.quietUntilActive) VoiceDecision.Notify("you asked for quiet") else null

    private fun ruleAloudAtAll(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? =
        if (!ctx.aloudAtAll) VoiceDecision.Notify("Speak aloud is set to Notifications only") else null

    private fun ruleRingingOrCall(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? = when {
        ctx.ringing -> VoiceDecision.Notify("the phone is ringing")
        ctx.inCall && !ctx.speakOnCalls -> VoiceDecision.Notify("on a call")
        else -> null
    }

    private fun ruleDnd(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? =
        if (ctx.dnd) VoiceDecision.Notify("Do Not Disturb is on") else null

    private fun ruleRingerSilentOrMedia(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? = when {
        req.kind == VoiceKind.CARD_SOUND && ctx.notOnRing -> VoiceDecision.Silent("the phone is not on ring")
        req.kind == VoiceKind.CARD_SOUND && ctx.mediaPlaying -> VoiceDecision.Silent("something is playing")
        req.kind != VoiceKind.AGENT_REPLY && ctx.silentRinger -> VoiceDecision.Notify("the phone is on silent")
        else -> null
    }

    private fun ruleLocked(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? = when (req.kind) {
        VoiceKind.APP_OPENED -> if (ctx.locked) VoiceDecision.Notify("the phone is locked") else null
        VoiceKind.SENSE_CHECK, VoiceKind.CARD_SOUND, VoiceKind.INCOMING_MESSAGE ->
            if (ctx.locked && !ctx.speakWhenLocked) VoiceDecision.Notify("the phone is locked") else null
        else -> null
    }

    private fun ruleHeadphonesOnly(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? = when (req.kind) {
        VoiceKind.SENSE_CHECK, VoiceKind.CARD_SOUND, VoiceKind.APP_OPENED, VoiceKind.INCOMING_MESSAGE ->
            if (!ctx.headphones && !ctx.speakerOk) {
                VoiceDecision.Notify("no headphones on, and speaking aloud on the speaker is off")
            } else {
                null
            }
        else -> null
    }

    private fun ruleDialer(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? =
        if (req.kind == VoiceKind.APP_OPENED && ctx.dialerOpen) {
            VoiceDecision.Notify("the phone app is open")
        } else {
            null
        }

    private fun ruleQuietHoursAndCooldown(req: VoiceRequest, ctx: VoiceContext): VoiceDecision? {
        if (req.kind != VoiceKind.APP_OPENED && req.kind != VoiceKind.INCOMING_MESSAGE) return null
        return when {
            ctx.quietHoursNow -> VoiceDecision.Notify("quiet hours")
            !req.ignoreCooldown && !ctx.cooldownOk -> VoiceDecision.Notify("cooldown")
            else -> null
        }
    }
}
