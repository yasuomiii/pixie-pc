package app.pixie.ai

import app.pixie.util.runCatchingC

import app.pixie.data.GoalEntity
import app.pixie.data.PixieRepository
import app.pixie.data.TaskEntity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class PlanStep(val title: String, val days: Int)

/** Zerlegt ein großes Ziel in kleine, terminierte Schritte. */
object GoalPlanner {
    private val zone get() = ZoneId.systemDefault()

    suspend fun plan(engine: ChatEngine, goal: GoalEntity, existing: List<String>): List<PlanStep> {
        val today = LocalDate.now(zone)
        val target = goal.targetDate?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val daysLeft = target?.let { java.time.temporal.ChronoUnit.DAYS.between(today, it).toInt().coerceAtLeast(1) }
        val system = "Du bist ein Planungs-Coach. Zerlege das Ziel in 5 bis 8 konkrete, kleine Schritte in sinnvoller Reihenfolge. " +
            "Jeder Schritt ist in höchstens ein paar Stunden machbar und beginnt mit einem Verb. Antworte AUSSCHLIESSLICH mit einem JSON-Array: " +
            "[{\"title\":\"…\",\"days\":3}] wobei days die Tage ab heute bis zur Erledigung sind (aufsteigend, ab 1)."
        val prompt = buildString {
            appendLine("Ziel: ${goal.title}")
            if (goal.why.isNotBlank()) appendLine("Warum es wichtig ist: ${goal.why}")
            appendLine("Heute ist ${today}.")
            if (daysLeft != null) appendLine("Das Ziel soll in $daysLeft Tagen erreicht sein. Der letzte Schritt liegt vor oder genau an diesem Tag.")
            else appendLine("Es gibt kein festes Datum. Verteile die Schritte über etwa 2 bis 6 Wochen.")
            if (existing.isNotEmpty()) appendLine("Diese Schritte gibt es schon (nicht wiederholen): ${existing.joinToString("; ")}")
        }
        val raw = engine.complete(system, prompt, thinking = true)
        return parse(raw, daysLeft)
    }

    fun parse(raw: String, maxDays: Int? = null): List<PlanStep> {
        val start = raw.indexOf('['); val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val arr = runCatchingC { AppJson.parseToJsonElement(raw.substring(start, end + 1)) as? JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val title = (o["title"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val d = (o["days"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: 3
            PlanStep(title.take(120), (if (maxDays != null) d.coerceIn(1, maxDays) else d.coerceIn(1, 120)))
        }.take(10)
    }

    /** Legt die Schritte als Aufgaben (mit Erinnerung) an. */
    suspend fun save(repo: PixieRepository, goal: GoalEntity, steps: List<PlanStep>) {
        val today = LocalDate.now(zone)
        steps.forEach { s ->
            val due = today.plusDays(s.days.toLong()).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            repo.saveTask(TaskEntity(repo.newId(), s.title, dueAt = due, hasTime = false, projectId = goal.projectId, goalId = goal.id, createdAt = System.currentTimeMillis()))
        }
    }
}
