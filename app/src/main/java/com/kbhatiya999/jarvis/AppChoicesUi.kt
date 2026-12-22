package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable
import com.kbhatiya999.jarvis.core.app.AppChoices
import com.kbhatiya999.jarvis.core.app.ModelsFacade

/** 134/1.1 Observes [AppChoices.changes] so Compose recomposes when any choice changes. */
@Composable
internal fun AppChoices.live(): AppChoices {
    changes.observe()
    return this
}

/** 136/1.1 Observes [ModelsFacade.changes] so Compose recomposes when any key or model choice changes. */
@Composable
internal fun ModelsFacade.live(): ModelsFacade {
    changes.observe()
    return this
}
