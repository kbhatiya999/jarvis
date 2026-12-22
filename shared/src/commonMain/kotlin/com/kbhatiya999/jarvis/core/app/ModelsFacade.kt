package com.kbhatiya999.jarvis.core.app

import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.memory.KeyHealth
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.PageTweak
import com.kbhatiya999.jarvis.core.memory.PingResult
import com.kbhatiya999.jarvis.core.memory.Ranked
import com.kbhatiya999.jarvis.core.memory.RoutingSnapshot
import com.kbhatiya999.jarvis.core.memory.TaskClass
import dev.freellm.ModelRef
import dev.freellm.ModelStats
import dev.freellm.Provider

/**
 * 136/1.1 Narrow facade for model-routing, free-tier limits, and provider API-key management.
 * Exposes `dev.freellm` value types ([Provider], [ModelRef], [ModelStats]) while keeping screens
 * free of [Memory] and [MemorySettings] references.
 */
interface ModelsFacade {
    val changes: Watchable<Int>

    var autoRanking: Boolean
    val freeCap: Int
    val freeReserve: Int
    val customModels: Map<Provider, List<String>>

    fun key(p: Provider): String?
    fun keyUsable(p: Provider): Boolean
    fun missingKeys(): List<Provider>
    fun providerGreyedOut(p: Provider): Boolean
    fun activeKey(p: Provider): MemorySettings.KeyEntry?
    fun keyEntries(p: Provider): List<MemorySettings.KeyEntry>
    fun keyValue(p: Provider, id: String): String?
    fun keyHealth(p: Provider, id: String): KeyHealth?
    fun keyPage(p: Provider, id: String? = null): String
    fun studioEmail(): String?
    fun setPageTweak(p: Provider, id: String, page: PageTweak)
    fun canAddKey(p: Provider): Boolean
    fun addKey(p: Provider, label: String, secret: String?, page: PageTweak = PageTweak(), activate: Boolean = true): MemorySettings.KeyEntry
    fun setKeySecret(p: Provider, id: String, secret: String?)
    fun removeKey(p: Provider, id: String)
    fun useKey(p: Provider, id: String)
    fun wakeKey(p: Provider, id: String)
    fun keyRestUntil(p: Provider, id: String): Long
    fun keyGroup(p: Provider, id: String): String
    fun keySameAs(p: Provider, id: String): String?
    fun setKeySameAs(p: Provider, id: String, other: String?)
    fun allowPrivate(p: Provider): Boolean
    fun setAllowPrivate(p: Provider, value: Boolean)
    fun pingResults(p: Provider, id: String): List<PingResult>

    fun freeHeldUntil(now: Long): Long
    fun freeUsed(now: Long): Int
    fun freeRemaining(now: Long): Int

    fun chosen(c: TaskClass): List<ModelRef>
    fun hasOwnChoice(c: TaskClass): Boolean
    fun resetChosen(c: TaskClass)
    fun isChecked(c: TaskClass, m: ModelRef): Boolean
    fun setChecked(c: TaskClass, m: ModelRef, on: Boolean)
    fun pinned(c: TaskClass): ModelRef?
    fun setPinned(c: TaskClass, m: ModelRef?)
    fun modelStats(m: ModelRef): ModelStats
    fun ranked(c: TaskClass, now: Long, background: Boolean = false): List<Ranked>
    fun custom(p: Provider): List<String>
    fun addCustom(p: Provider, id: String)
    fun removeCustom(p: Provider, id: String)
    fun routingSnapshot(): RoutingSnapshot

    fun keySaved(p: Provider)
    fun testKeyAsync(p: Provider, keyId: String, everyFree: Boolean = false, progress: (String) -> Unit = {}, done: () -> Unit = {})
    suspend fun testAllKeys(background: Boolean = false, progress: (String) -> Unit = {})
    suspend fun testModel(m: ModelRef)
}

/** Thin adapter implementing [ModelsFacade] over [Memory] and [Memory.settings]. */
internal class MemoryModelsFacade(private val memory: Memory) : ModelsFacade {
    private val settings: MemorySettings get() = memory.settings

    override val changes: Watchable<Int> get() = settings.changes

    override var autoRanking: Boolean
        get() = settings.autoRanking
        set(value) { settings.autoRanking = value }
    override val freeCap: Int get() = settings.freeCap
    override val freeReserve: Int get() = settings.freeReserve
    override val customModels: Map<Provider, List<String>> get() = settings.customModels

    override fun key(p: Provider): String? = settings.key(p)
    override fun keyUsable(p: Provider): Boolean = settings.keyUsable(p)
    override fun missingKeys(): List<Provider> = settings.missingKeys()
    override fun providerGreyedOut(p: Provider): Boolean = settings.providerGreyedOut(p)
    override fun activeKey(p: Provider): MemorySettings.KeyEntry? = settings.activeKey(p)
    override fun keyEntries(p: Provider): List<MemorySettings.KeyEntry> = settings.keyEntries(p)
    override fun keyValue(p: Provider, id: String): String? = settings.keyValue(p, id)
    override fun keyHealth(p: Provider, id: String): KeyHealth? = settings.keyHealth(p, id)
    override fun keyPage(p: Provider, id: String?): String = settings.keyPage(p, id)
    override fun studioEmail(): String? = settings.studioEmail()
    override fun setPageTweak(p: Provider, id: String, page: PageTweak) = settings.setPageTweak(p, id, page)
    override fun canAddKey(p: Provider): Boolean = settings.canAddKey(p)
    override fun addKey(p: Provider, label: String, secret: String?, page: PageTweak, activate: Boolean): MemorySettings.KeyEntry =
        settings.addKey(p, label, secret, page, activate)
    override fun setKeySecret(p: Provider, id: String, secret: String?) = settings.setKeySecret(p, id, secret)
    override fun removeKey(p: Provider, id: String) = settings.removeKey(p, id)
    override fun useKey(p: Provider, id: String) = settings.useKey(p, id)
    override fun wakeKey(p: Provider, id: String) = settings.wakeKey(p, id)
    override fun keyRestUntil(p: Provider, id: String): Long = settings.keyRestUntil(p, id)
    override fun keyGroup(p: Provider, id: String): String = settings.keyGroup(p, id)
    override fun keySameAs(p: Provider, id: String): String? = settings.keySameAs(p, id)
    override fun setKeySameAs(p: Provider, id: String, other: String?) = settings.setKeySameAs(p, id, other)
    override fun allowPrivate(p: Provider): Boolean = settings.allowPrivate(p)
    override fun setAllowPrivate(p: Provider, value: Boolean) = settings.setAllowPrivate(p, value)
    override fun pingResults(p: Provider, id: String): List<PingResult> = settings.pingResults(p, id)

    override fun freeHeldUntil(now: Long): Long = settings.freeHeldUntil(now)
    override fun freeUsed(now: Long): Int = settings.freeUsed(now)
    override fun freeRemaining(now: Long): Int = settings.freeRemaining(now)

    override fun chosen(c: TaskClass): List<ModelRef> = settings.chosen(c)
    override fun hasOwnChoice(c: TaskClass): Boolean = settings.hasOwnChoice(c)
    override fun resetChosen(c: TaskClass) = settings.resetChosen(c)
    override fun isChecked(c: TaskClass, m: ModelRef): Boolean = settings.isChecked(c, m)
    override fun setChecked(c: TaskClass, m: ModelRef, on: Boolean) = settings.setChecked(c, m, on)
    override fun pinned(c: TaskClass): ModelRef? = settings.pinned(c)
    override fun setPinned(c: TaskClass, m: ModelRef?) = settings.setPinned(c, m)
    override fun modelStats(m: ModelRef): ModelStats = settings.modelStats(m)
    override fun ranked(c: TaskClass, now: Long, background: Boolean): List<Ranked> = settings.ranked(c, now, background)
    override fun custom(p: Provider): List<String> = settings.custom(p)
    override fun addCustom(p: Provider, id: String) = settings.addCustom(p, id)
    override fun removeCustom(p: Provider, id: String) = settings.removeCustom(p, id)
    override fun routingSnapshot(): RoutingSnapshot = memory.routingSnapshot()

    override fun keySaved(p: Provider) = memory.keySaved(p)
    override fun testKeyAsync(p: Provider, keyId: String, everyFree: Boolean, progress: (String) -> Unit, done: () -> Unit) =
        memory.testKeyAsync(p, keyId, everyFree, progress, done)
    override suspend fun testAllKeys(background: Boolean, progress: (String) -> Unit) = memory.testAllKeys(background, progress)
    override suspend fun testModel(m: ModelRef) = memory.testModel(m)
}
