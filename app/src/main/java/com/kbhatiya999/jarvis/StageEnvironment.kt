package com.kbhatiya999.jarvis

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.stage.MotionTier
import com.kbhatiya999.jarvis.core.stage.StageContext

/** 76/6.3 What the phone says about motion: the system's "remove animations" (animator scale 0) and Battery Saver force a still stage. */
object StageEnvironment {
    fun systemAnimationsOff(context: Context): Boolean =
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    fun batterySaver(context: Context): Boolean = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true

    /** The context the stage uses now. [quiet]: a call or a voice session is going. */
    fun context(context: Context, settings: MemorySettings, quiet: Boolean): StageContext = StageContext(
        tier = MotionTier.effective(settings.stageMotion, systemAnimationsOff(context), batterySaver(context)),
        soundEnabled = settings.stageSound,
        quiet = quiet,
        ambientEnabled = settings.stageAmbient,
        stealth = settings.stealthMode,
    )
}
