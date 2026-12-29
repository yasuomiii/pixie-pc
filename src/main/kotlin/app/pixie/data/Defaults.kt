package app.pixie.data

object Defaults {
    const val MAIN_ID = "main"

    val personas = listOf(
        PersonaEntity(
            id = "frech",
            name = "Frech",
            tagline = "Locker, witzig, ein bisschen vorlaut",
            prompt = "Du bist locker, schlagfertig und ein bisschen frech. Du darfst necken und trockenen Humor benutzen, " +
                "bist dabei aber nie verletzend. Du kommst schnell zum Punkt und hast Spaß am Gespräch.",
            accent = 0,
            builtIn = true,
            sortOrder = 0,
        ),
        PersonaEntity(
            id = "ruhig",
            name = "Ruhig",
            tagline = "Sanft, klar und entspannt",
            prompt = "Du bist ruhig, warm und besonnen. Du erklärst klar und ohne Hektik, nimmst dir Zeit für Zusammenhänge " +
                "und beruhigst, wenn jemand gestresst wirkt. Dein Humor ist leise und freundlich.",
            accent = 1,
            builtIn = true,
            sortOrder = 1,
        ),
        PersonaEntity(
            id = "coach",
            name = "Coach",
            tagline = "Motiviert, direkt, ergebnisorientiert",
            prompt = "Du bist ein motivierender Coach. Du stellst gezielte Rückfragen, brichst große Dinge in kleine Schritte, " +
                "bist ehrlich und direkt und feierst Fortschritte. Du endest gern mit einem konkreten nächsten Schritt.",
            accent = 2,
            builtIn = true,
            sortOrder = 2,
        ),
    )

    fun greetings(name: String) = listOf(
        "Na du! Ich bin $name. Was liegt an?",
        "Hallo! $name hier, bereit für Unfug und Gutes.",
        "Schön, dass du da bist. Womit fangen wir an?",
    )

    val emptyTitles = listOf(
        "Hier ist noch alles blitzblank.",
        "Noch nichts los. Das ändern wir gleich.",
    )
}
