package com.kbhatiya999.jarvis

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import com.kbhatiya999.jarvis.core.app.AppChoices
import com.kbhatiya999.jarvis.core.stage.MotionTier
import com.kbhatiya999.jarvis.core.stage.StageContext

/** 76/6.3 What the phone says about motion: the system's "remove animations" (animator scale 0) forces a still stage; Battery Saver caps full motion at reduced so moment reactions stay (§11). */
object StageEnvironment {
    fun systemAnimationsOff(context: Context): Boolean =
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    fun batterySaver(context: Context): Boolean = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true

    /** The context the stage uses now. [quiet]: a call or a voice session is going. */
    fun context(context: Context, settings: AppChoices, quiet: Boolean): StageContext = StageContext(
        tier = MotionTier.effective(settings.stageMotion, systemAnimationsOff(context), batterySaver(context)),
        soundEnabled = false,
        quiet = quiet,
        ambientEnabled = settings.stageAmbient && !batterySaver(context), // 145/8.2 loops rest in Battery Saver, reactions stay
    )
}
