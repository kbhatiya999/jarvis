package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable
import com.kbhatiya999.jarvis.core.app.AppChoices

/** 134/1.1 Observes [AppChoices.changes] so Compose recomposes when any choice changes. */
@Composable
internal fun AppChoices.live(): AppChoices {
    changes.observe()
    return this
}
