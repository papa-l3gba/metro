package com.ludwig.metrostart

import java.util.Locale

/**
 * The Amazon shopping tile's live back (Ludwig, Dec 19): its own delivery notifications read as
 * a Windows Phone package tile, a big thin status ("arriving today", "delivered") over the item.
 * Only words found in Amazon's own notification are used; nothing is made up. Never throws.
 */
object AmazonInfo {

    private val packages = setOf(
        "com.amazon.mShop.android.shopping",
        "in.amazon.mShop.android.shopping",
        "com.amazon.windowshop",
    )

    /** The Amazon shopping app (not Amazon Music, Prime Video, Kindle, Alexa...). */
    @JvmStatic
    fun isAmazon(pkg: String?, label: String?): Boolean {
        val p = pkg.orEmpty()
        if (p in packages || p.startsWith("com.amazon.mShop")) return true
        val l = label.orEmpty().trim().lowercase(Locale.ROOT)
        return l == "amazon" || l == "amazon shopping"
    }

    /** One status: the words to show and the patterns that find it (English and French). */
    private class Rule(val en: String, val fr: String, val re: Regex)

    private fun r(en: String, fr: String, p: String) = Rule(en, fr, Regex(p, RegexOption.IGNORE_CASE))

    // most specific first: "out for delivery" before "delivery", "delivered" before "arriving"
    private val rules = listOf(
        r("delayed", "en retard", """\b(delayed|running late|retard[ée]?e?|retard)"""),
        r("delivered", "livré", """\b(delivered|livr[ée]e?s?\b|a été livré)"""),
        r("out for delivery", "en livraison", """(out for delivery|en cours de livraison|en livraison)"""),
        r("arriving today", "arrive aujourd'hui", """((arriv\w*|deliver\w*|livr\w*).{0,20}(today|aujourd'hui|aujourd’hui))"""),
        r("arriving tomorrow", "arrive demain", """((arriv\w*|deliver\w*|livr\w*).{0,20}(tomorrow|demain))"""),
        r("shipped", "expédié", """\b(shipped|dispatched|exp[ée]di[ée]e?s?)\b"""),
        r("refund", "remboursement", """\b(refund\w*|rembours\w*)"""),
        r("ordered", "commandé", """\b(order (placed|confirmed)|commande (confirm[ée]e|pass[ée]e)|ordered)\b"""),
    )

    private val arrivingDay = Regex(
        """\b(?:arriving|arrives|arrive)\s+(?:on\s+|le\s+)?(monday|tuesday|wednesday|thursday|friday|saturday|sunday|lundi|mardi|mercredi|jeudi|vendredi|samedi|dimanche)""",
        RegexOption.IGNORE_CASE,
    )

    private val frenchHint = Regex("""\b(votre|vos|colis|commande|livr|aujourd|demain|exp[ée]di)""", RegexOption.IGNORE_CASE)

    /**
     * The delivery status found in [title] + [text], lower case, or null when the message isn't
     * about an order (deals, ads...): then the tile shows the message as it is.
     */
    @JvmStatic
    fun status(title: String?, text: String?): String? = runCatching {
        val all = "${title.orEmpty()} ${text.orEmpty()}"
        if (all.isBlank()) return@runCatching null
        val fr = frenchHint.containsMatchIn(all)
        arrivingDay.find(all)?.let { m ->
            val day = m.groupValues[1].lowercase(Locale.ROOT)
            // "delivered" wins over the planned day if both are there
            if (!rules[1].re.containsMatchIn(all)) return@runCatching if (fr) "arrive $day" else "arriving $day"
        }
        val hit = rules.firstOrNull { it.re.containsMatchIn(all) } ?: return@runCatching null
        if (fr) hit.fr else hit.en
    }.getOrNull()
}
