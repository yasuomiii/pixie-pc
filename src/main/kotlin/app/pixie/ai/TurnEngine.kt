package app.pixie.ai

import app.pixie.data.Source

/** Alles, was der Agent von einem Modell-Router braucht. ChatEngine ist die echte Umsetzung, Tests nutzen eine einfache Attrappe. */
interface TurnEngine {
    suspend fun turn(
        system: String,
        msgs: List<Msg>,
        thinking: Boolean,
        tools: List<ToolDef>,
        onProvider: (String) -> Unit,
        onDelta: (String) -> Unit,
        onSources: (List<Source>) -> Unit = {},
        light: Boolean = false,
        background: Boolean = false,
    ): TurnOut
}
