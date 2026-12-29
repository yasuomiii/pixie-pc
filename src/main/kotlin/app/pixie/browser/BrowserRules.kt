package app.pixie.browser

/** Die Sicherheitsregeln des Browser-Werkzeugs, bewusst als reine Funktionen (gut testbar). */
object BrowserRules {
    private val commit = Regex("kaufen|bestellen|buchen|bezahlen|zahlungspflichtig|jetzt kaufen|kostenpflichtig|verbindlich|reservieren|abschließen|absenden|abschicken|senden|übermitteln|bestätigen|\\b(buy|order|pay|purchase|book|checkout now|place order|confirm|submit|send)\\b", RegexOption.IGNORE_CASE)
    private val searchy = Regex("such|search|finden|\\bgo\\b|los\\b|filter|anwenden|weiter|mehr|zeigen|anzeigen|laden|sortier|in den warenkorb|warenkorb|zur kasse|merken|wunschliste", RegexOption.IGNORE_CASE)
    private val sensitive = Regex("passw|kennwort|\\bpin\\b|cvv|cvc|kartennummer|kreditkarte|card.?number|cc-number|cc-csc|iban|bic|sicherheitscode|\\btan\\b|otp|geheim|secret|ausweis|steuer-?id|sozialversicherung", RegexOption.IGNORE_CASE)

    /** Ist ein Klick auf dieses Element ein verbindlicher Schritt (Absenden, Kaufen, Buchen), der nur mit Freigabe geht? */
    fun isCommitting(label: String, type: String, tag: String): Boolean {
        val l = label.trim()
        if (searchy.containsMatchIn(l) && !commit.containsMatchIn(l)) return false
        if (commit.containsMatchIn(l)) return true
        return type.equals("submit", true) && !searchy.containsMatchIn(l)
    }

    private val captchaWords = Regex("captcha|ich bin kein roboter|i'?m not a robot|bist du ein mensch|are you (a )?human|ungewöhnlichen datenverkehr|unusual traffic|sicherheitsüberprüfung|verify you are human|checking your browser", RegexOption.IGNORE_CASE)

    /** Muss hier die Person selbst ran (CAPTCHA oder Anmeldung)? Text für das Modell oder null. */
    fun handoff(captchaFrame: Boolean, passwordField: Boolean, text: String): String? = when {
        captchaFrame || (text.length < 1500 && captchaWords.containsMatchIn(text)) -> "Die Seite verlangt eine Prüfung, ob ein Mensch da ist (CAPTCHA). Die löst du nie selbst und umgehst sie nicht. Bitte die Person mit browser_show, sie zu lösen, und lies danach neu."
        passwordField -> "Hier ist eine Anmeldung. Brauchst du sie für den Auftrag, bitte die Person mit browser_show, sich selbst anzumelden. Sonst mach ohne Anmeldung weiter."
        else -> null
    }

    /** Ist das ein Suchfeld? Nur dort darf Pixie selbst Enter drücken, überall sonst wäre das ein Absenden. */
    fun isSearchField(type: String, name: String, label: String): Boolean =
        type.equals("search", true) || Regex("\\b(q|query|search|suche?|suchbegriff|search_query|keywords?)\\b", RegexOption.IGNORE_CASE).containsMatchIn(name) || Regex("^(suche?n?|search)\\b", RegexOption.IGNORE_CASE).containsMatchIn(label.trim())

    /** Felder, in die Pixie nie selbst tippt: Passwörter, PINs, Karten- und Bankdaten. */
    fun isSensitiveField(type: String, name: String, label: String, autocomplete: String = ""): Boolean =
        type.equals("password", true) || sensitive.containsMatchIn("$name $label $autocomplete")

    /** Nur normale Webadressen, keine lokalen oder privaten Ziele und keine anderen Arten von Links. */
    fun isAllowedUrl(url: String): Boolean {
        val u = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return false
        if (u.scheme != "https" && u.scheme != "http") return false
        val h = (u.host ?: return false).lowercase()
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".internal")) return false
        if (Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(h)) {
            val p = h.split('.').map { it.toInt() }
            if (p[0] == 10 || p[0] == 127 || p[0] == 0 || (p[0] == 169 && p[1] == 254) || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168)) return false
        }
        return !h.contains(':')
    }
}
