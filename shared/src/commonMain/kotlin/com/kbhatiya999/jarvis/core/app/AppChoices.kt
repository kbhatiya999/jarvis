package com.kbhatiya999.jarvis.core.app

import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.memory.ConnectionMode
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.Neo4jLoginDraft
import com.kbhatiya999.jarvis.core.memory.PendingHandOff
import com.kbhatiya999.jarvis.core.memory.WakeLog
import com.kbhatiya999.jarvis.core.persona.PersonaPlugin
import com.kbhatiya999.jarvis.core.stage.MotionTier

/**
 * 134/1.1 Narrow settings-choices facade for screens (`docs/low-level/8-architecture-flaws.md` A5).
 * Screens read and write user-facing choices through this interface instead of holding [MemorySettings].
 * Intentionally excludes `dev.freellm` provider-key APIs so `core.app` stays free of model-vendor types.
 */
interface AppChoices {
    val changes: Watchable<Int>

    // Connection & setup status
    val memoryState: MemoryState
    var connectionMode: ConnectionMode
    var mcpUrl: String
    val hasSavedMemoryConfig: Boolean
    val neo4jConfigured: Boolean
    val graphReady: Boolean
    val graphConnected: Boolean
    val graphLayout: String?
    var neo4jUrl: String
    var neo4jUser: String
    var neo4jPassword: String
    var neo4jDatabase: String
    var neo4jLoginDraft: Neo4jLoginDraft?
    var oauthSignedIn: Boolean
    var setupHidden: Boolean
    var setupGate: Boolean

    // Google accounts & Gemini setup
    var googleEmail: String
    fun webEmail(): String?
    fun googleEmails(): List<String>
    fun addGoogleEmail(email: String, makeDefault: Boolean = false): Boolean
    fun removeGoogleEmail(email: String)
    fun routineAccounts(): Map<String, Long>
    var connectorAdded: Boolean
    var geminiTested: Boolean
    var geminiSkipped: Boolean
    var geminiTestToken: String?
    var geminiHomeConfirmed: Boolean
    var geminiQuotaUntil: Long
    var skillAdded: Boolean
    var skillPendingVerify: Boolean
    fun skillLocalVersion(name: String): Int
    fun setSkillLocalVersion(name: String, version: Int)
    fun skillInGemini(name: String): String
    fun skillRecreate(name: String): String
    fun geminiCardNotes(): List<String>
    fun pendingHandOffs(): List<PendingHandOff>
    val handoverBatchSize: Int

    // Backup & conversion state
    var snapshotAttested: Boolean
    val backupComplete: Boolean
    val backupFile: String?
    val backupNodes: Long
    val backupRelationships: Long
    val convertStage: String?

    // Daily rhythm & quiet mode
    val quietUntil: Long
    var freeFromHour: Int
    var sleepHours: Int
    var proactive: Boolean
    var dailyCap: Int
    var speakBudget: Int
    var wakeActiveOnOpen: Boolean
    fun wakeLog(): WakeLog
    var reviewWeeklyDay: Int
    var reviewWeeklyAtMin: Int
    var keepTalkRecordings: Boolean
    var paymentMode: Boolean
    fun briefCooldownMinutes(kind: com.kbhatiya999.jarvis.core.memory.Briefs.Kind): Int
    fun briefLast(kind: com.kbhatiya999.jarvis.core.memory.Briefs.Kind): com.kbhatiya999.jarvis.core.memory.Briefs.Last?
    fun briefRuns(): List<com.kbhatiya999.jarvis.core.memory.Briefs.Run>

    // Stage, appearance & persona plugins
    var stageMotion: MotionTier
    val stageAmbient: Boolean
    val revealSpeed: String
    var activePersonaPluginId: String
    fun activePersonaPlugin(): PersonaPlugin
    fun personaPluginPacks(): List<String>
    var installedPackPersonas: List<String>
    fun addPersonaPluginPack(id: String, rawJson: String)
    fun removePersonaPluginPack(id: String)
    fun personaPhotoFolder(pluginId: String): String?
    fun setPersonaPhotoFolder(pluginId: String, uri: String?)
    fun personaAudioFolder(pluginId: String): String?
    fun setPersonaAudioFolder(pluginId: String, uri: String?)
    fun personaGifFolder(pluginId: String): String?
    fun personaAudioTrim(pluginId: String): Pair<Long, Long>
    fun setPersonaAudioTrim(pluginId: String, startMs: Long, endMs: Long)
}

/** Thin adapter implementing [AppChoices] over [MemorySettings]. */
internal class MemoryAppChoices(private val settings: MemorySettings) : AppChoices {
    override val changes: Watchable<Int> get() = settings.changes

    override val memoryState: MemoryState get() = settings.memoryState
    override var connectionMode: ConnectionMode
        get() = settings.connectionMode
        set(value) { settings.connectionMode = value }
    override var mcpUrl: String
        get() = settings.mcpUrl
        set(value) { settings.mcpUrl = value }
    override val hasSavedMemoryConfig: Boolean get() = settings.hasSavedMemoryConfig
    override val neo4jConfigured: Boolean get() = settings.neo4jConfigured
    override val graphReady: Boolean get() = settings.graphReady
    override val graphConnected: Boolean get() = settings.graphConnected
    override val graphLayout: String? get() = settings.graphLayout
    override var neo4jUrl: String
        get() = settings.neo4jUrl
        set(value) { settings.neo4jUrl = value }
    override var neo4jUser: String
        get() = settings.neo4jUser
        set(value) { settings.neo4jUser = value }
    override var neo4jPassword: String
        get() = settings.neo4jPassword
        set(value) { settings.neo4jPassword = value }
    override var neo4jDatabase: String
        get() = settings.neo4jDatabase
        set(value) { settings.neo4jDatabase = value }
    override var neo4jLoginDraft: Neo4jLoginDraft?
        get() = settings.neo4jLoginDraft
        set(value) { settings.neo4jLoginDraft = value }
    override var oauthSignedIn: Boolean
        get() = settings.oauthSignedIn
        set(value) { settings.oauthSignedIn = value }
    override var setupHidden: Boolean
        get() = settings.setupHidden
        set(value) { settings.setupHidden = value }
    override var setupGate: Boolean
        get() = settings.setupGate
        set(value) { settings.setupGate = value }

    override var googleEmail: String
        get() = settings.googleEmail
        set(value) { settings.googleEmail = value }
    override fun webEmail(): String? = settings.webEmail()
    override fun googleEmails(): List<String> = settings.googleEmails()
    override fun addGoogleEmail(email: String, makeDefault: Boolean): Boolean = settings.addGoogleEmail(email, makeDefault)
    override fun removeGoogleEmail(email: String) = settings.removeGoogleEmail(email)
    override fun routineAccounts(): Map<String, Long> = settings.routineAccounts()
    override var connectorAdded: Boolean
        get() = settings.connectorAdded
        set(value) { settings.connectorAdded = value }
    override var geminiTested: Boolean
        get() = settings.geminiTested
        set(value) { settings.geminiTested = value }
    override var geminiSkipped: Boolean
        get() = settings.geminiSkipped
        set(value) { settings.geminiSkipped = value }
    override var geminiTestToken: String? get() = settings.geminiTestToken; set(v) { settings.geminiTestToken = v }
    override var geminiHomeConfirmed: Boolean
        get() = settings.geminiHomeConfirmed
        set(value) { settings.geminiHomeConfirmed = value }
    override var geminiQuotaUntil: Long
        get() = settings.geminiQuotaUntil
        set(value) { settings.geminiQuotaUntil = value }
    override var skillAdded: Boolean
        get() = settings.skillAdded
        set(value) { settings.skillAdded = value }
    override var skillPendingVerify: Boolean
        get() = settings.skillPendingVerify
        set(value) { settings.skillPendingVerify = value }
    override fun skillLocalVersion(name: String): Int = settings.skillLocalVersion(name)
    override fun setSkillLocalVersion(name: String, version: Int) = settings.setSkillLocalVersion(name, version)
    override fun skillInGemini(name: String): String = settings.skillInGemini(name)
    override fun skillRecreate(name: String): String = settings.skillRecreate(name)
    override fun geminiCardNotes(): List<String> = settings.geminiCardNotes()
    override fun pendingHandOffs(): List<PendingHandOff> = settings.pendingHandOffs()
    override val handoverBatchSize: Int get() = settings.handoverBatchSize

    override var snapshotAttested: Boolean
        get() = settings.snapshotAttested
        set(value) { settings.snapshotAttested = value }
    override val backupComplete: Boolean get() = settings.backupComplete
    override val backupFile: String? get() = settings.backupFile
    override val backupNodes: Long get() = settings.backupNodes
    override val backupRelationships: Long get() = settings.backupRelationships
    override val convertStage: String? get() = settings.convertStage

    override val quietUntil: Long get() = settings.quietUntil
    override var freeFromHour: Int
        get() = settings.freeFromHour
        set(value) { settings.freeFromHour = value }
    override var sleepHours: Int
        get() = settings.sleepHours
        set(value) { settings.sleepHours = value }
    override var proactive: Boolean
        get() = settings.proactive
        set(value) { settings.proactive = value }
    override var dailyCap: Int
        get() = settings.dailyCap
        set(value) { settings.dailyCap = value }
    override var speakBudget: Int
        get() = settings.speakBudget
        set(value) { settings.speakBudget = value }
    override var wakeActiveOnOpen: Boolean
        get() = settings.wakeActiveOnOpen
        set(value) { settings.wakeActiveOnOpen = value }
    override fun wakeLog(): WakeLog = settings.wakeLog()
    override var reviewWeeklyDay: Int
        get() = settings.reviewWeeklyDay
        set(value) { settings.reviewWeeklyDay = value }
    override var reviewWeeklyAtMin: Int
        get() = settings.reviewWeeklyAtMin
        set(value) { settings.reviewWeeklyAtMin = value }
    override var keepTalkRecordings: Boolean
        get() = settings.keepTalkRecordings
        set(value) { settings.keepTalkRecordings = value }
    override var paymentMode: Boolean
        get() = settings.paymentMode
        set(value) { settings.paymentMode = value }
    override fun briefCooldownMinutes(kind: com.kbhatiya999.jarvis.core.memory.Briefs.Kind): Int = settings.briefCooldownMinutes(kind)
    override fun briefLast(kind: com.kbhatiya999.jarvis.core.memory.Briefs.Kind): com.kbhatiya999.jarvis.core.memory.Briefs.Last? = settings.briefLast(kind)
    override fun briefRuns(): List<com.kbhatiya999.jarvis.core.memory.Briefs.Run> = settings.briefRuns()

    override var stageMotion: MotionTier
        get() = settings.stageMotion
        set(value) { settings.stageMotion = value }
    override val stageAmbient: Boolean get() = settings.stageAmbient
    override val revealSpeed: String get() = settings.revealSpeed
    override var activePersonaPluginId: String
        get() = settings.activePersonaPluginId
        set(value) { settings.activePersonaPluginId = value }
    override fun activePersonaPlugin(): PersonaPlugin = settings.activePersonaPlugin()
    override fun personaPluginPacks(): List<String> = settings.personaPluginPacks()
    override var installedPackPersonas: List<String>
        get() = settings.installedPackPersonas
        set(value) { settings.installedPackPersonas = value }
    override fun addPersonaPluginPack(id: String, rawJson: String) = settings.addPersonaPluginPack(id, rawJson)
    override fun removePersonaPluginPack(id: String) = settings.removePersonaPluginPack(id)
    override fun personaPhotoFolder(pluginId: String): String? = settings.personaPhotoFolder(pluginId)
    override fun setPersonaPhotoFolder(pluginId: String, uri: String?) = settings.setPersonaPhotoFolder(pluginId, uri)
    override fun personaAudioFolder(pluginId: String): String? = settings.personaAudioFolder(pluginId)
    override fun setPersonaAudioFolder(pluginId: String, uri: String?) = settings.setPersonaAudioFolder(pluginId, uri)
    override fun personaGifFolder(pluginId: String): String? = settings.personaGifFolder(pluginId)
    override fun personaAudioTrim(pluginId: String): Pair<Long, Long> = settings.personaAudioTrim(pluginId)
    override fun setPersonaAudioTrim(pluginId: String, startMs: Long, endMs: Long) = settings.setPersonaAudioTrim(pluginId, startMs, endMs)
}
