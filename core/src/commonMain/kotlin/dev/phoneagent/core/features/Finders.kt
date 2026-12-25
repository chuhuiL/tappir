package dev.phoneagent.core.features

/** Something found on the page without a model. [value] is ready to use, [spot] is where it stands. */
internal data class Found(val value: String, val spot: Spot)

/** Phone numbers, web and mail addresses, street addresses, tracking and pick-up codes. */
internal class Finders(private val page: Page) {

    val urls: List<Found> by lazy {
        scan(URL) { m, line ->
            var url = m.value.trimEnd('.', ',', ';', ':', '!', '?', '\'', '"', '*')
            while (url.endsWith(")") && url.count { it == ')' } > url.count { it == '(' }) url = url.dropLast(1)
            val rest = line.substring(m.range.first + url.length)
            // Cut off by the page: it would open something else.
            if (rest.startsWith("…") || rest.startsWith("..") || url.endsWith("…")) return@scan null
            val full = if (url.startsWith("http", ignoreCase = true)) url else "https://$url"
            val host = full.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            // https://bank.com@evil.com goes to evil.com. Nobody needs that.
            if ('@' in host || '.' !in host || host.endsWith(".")) null else full
        }.distinctBy { it.value }
    }

    val emails: List<Found> by lazy { scan(EMAIL) { m, _ -> m.value.trimEnd('.', '-') }.distinctBy { it.value.lowercase() } }

    val phones: List<Found> by lazy {
        (PHONES.flatMap { scan(it, ::phone) } + scan(SERVICE) { m, line -> m.value.takeIf { CALL_WORDS.containsMatchIn(line) } })
            .sortedWith(compareBy({ it.spot.line }, { it.spot.from }, { -it.spot.to }))
            .fold(emptyList<Found>()) { all, f -> if (all.any { it.spot.line == f.spot.line && f.spot.from < it.spot.to && it.spot.from < f.spot.to }) all else all + f }
            .distinctBy { it.value }
    }

    private fun phone(m: MatchResult, line: String): String? {
        val before = line.substring(0, m.range.first).takeLast(24)
        if (NOT_A_PHONE.containsMatchIn(before) && !CALL_WORDS.containsMatchIn(before)) return null
        val digits = m.value.filter { it.isDigit() }
        val bare = digits.removePrefix("0086").removePrefix("86")
        return when {
            bare.length == 11 && bare[0] == '1' && (digits != bare || !m.value.startsWith("+")) -> bare
            m.value.startsWith("+") -> "+$digits".takeIf { digits.length in 8..15 }
            else -> digits
        }
    }

    /** The digits of every number on the page, for checking a number the model gave. */
    fun hasNumber(number: String): Spot? {
        val wanted = fold(number).filter { it.isDigit() || it == '+' }
        if (wanted.count { it.isDigit() } < 3) return null
        phones.firstOrNull { it.value == wanted || it.value == wanted.removePrefix("+86") }?.let { return it.spot }
        return scan(NUMBER) { m, _ -> m.value.filter { it.isDigit() || it == '+' }.takeIf { it == wanted } }.firstOrNull()?.spot
    }

    val places: List<Found> by lazy {
        val labelled = page.lines.indices.mapNotNull { i ->
            val flat = page.lines[i].flat
            val label = PLACE_LABEL.find(flat) ?: return@mapNotNull null
            val start = label.range.last + 1
            if (flat.substring(start).isNotBlank()) {
                // "地点 国家大剧院" at the start of a line is a label too. "where are you" is not.
                if (flat[start - 1] != ':' && (label.range.first > 0 || !hasChinese(label.value))) return@mapNotNull null
                val end = PLACE_END.find(flat, start)?.range?.first ?: flat.length
                place(Spot(i, start, end))
            } else {
                // "地址" on one line, the address on the next.
                if (flat.substring(0, label.range.first).isNotBlank()) return@mapNotNull null
                page.lines.getOrNull(i + 1)?.let { next -> place(Spot(i + 1, 0, next.text.length)) }
            }
        }
        val streets = scan(STREET) { m, _ -> m.value }.map { f ->
            // The pattern starts as early as it can. "我们在北京市…" starts at 北京市.
            val head = page.text(f.spot)
            val road = ROAD.find(fold(head))!!.range.first
            val cut = fold(head).substring(0, road).indexOfLast { it in "在到于去往是至从来了住" } + 1
            Found(head.substring(cut), f.spot.copy(from = f.spot.from + cut))
        } + scan(STREET_EN) { m, _ -> m.value }
        (labelled + streets).fold(emptyList()) { all, f -> if (all.any { f.value in it.value || it.value in f.value }) all else all + f }
    }

    private fun place(s: Spot): Found? {
        val text = page.text(s).trim()
        if (text.length !in 2..80 || text.none { it.isLetter() } || NOT_A_PLACE.containsMatchIn(fold(text)) || page.times.any { it.line == s.line && it.start != null }) return null
        return Found(text, s)
    }

    val codes: List<Found> by lazy {
        val labelled = scan(CODE_LABEL) { m, _ -> m.groupValues[1].takeIf(::looksLikeCode) }
        val below = page.lines.indices.drop(1).mapNotNull { i ->
            val value = page.lines[i].flat.trim()
            if (CODE_LABEL_ALONE.matches(page.lines[i - 1].flat.trim()) && CODE.matches(value) && looksLikeCode(value)) Found(value, Spot(i, 0, page.lines[i].text.length)) else null
        }
        (labelled + below + scan(PARCEL) { m, _ -> m.value }).filterNot { Private.speaksOfCodes(page.lines[it.spot.line].text) || Private.isCardNumber(it.value) }.distinctBy { it.value }
    }

    private fun looksLikeCode(s: String) = s.count { it.isDigit() } > 1 || s.length >= 5 && s.none { it.isLowerCase() }

    private fun scan(regex: Regex, value: (MatchResult, String) -> String?): List<Found> = page.lines.flatMapIndexed { i, line ->
        regex.findAll(line.flat).mapNotNull { m -> value(m, line.flat)?.let { Found(it, Spot(i, m.range.first, m.range.last + 1)) } }.toList()
    }

    private companion object {
        fun words(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

        val URL = words("(?<![A-Za-z0-9@._/-])(?:https?://[^\\s\\u4e00-\\u9fff\\u3000-\\u303f<>\"“”|\\\\^`\\{\\}…]+|(?:www\\.)?(?:[a-z0-9](?:[a-z0-9-]{0,40}[a-z0-9])?\\.)+(?:com|cn|net|org|io|gov|edu|co|app|dev|me|info|top|xyz|shop|site|cc|tv|ai|uk|de|jp|fr|eu)(?![A-Za-z0-9@-])(?:/[^\\s\\u4e00-\\u9fff\\u3000-\\u303f<>\"“”|\\\\^`\\{\\}…]*)?)")
        val EMAIL = words("(?<![A-Z0-9._%+-])[A-Z0-9][A-Z0-9._%+-]{0,63}@(?:[A-Z0-9-]+\\.)+[A-Z]{2,12}(?![A-Z0-9])")

        val PHONES = listOf(
            "(?:(?:\\+|00)?86[ -]?)?1[3-9][0-9][ -]?[0-9]{4}[ -]?[0-9]{4}",
            "(?:\\(0[0-9]{2,3}\\)|0[0-9]{2,3})[ -]?[2-9][0-9]{2,3}[ -]?[0-9]{4}",
            "[48]00[ -]?[0-9]{3}[ -]?[0-9]{4}|[48]00[ -]?[0-9]{4}[ -]?[0-9]{3}",
            "\\+[1-9][0-9]{0,2}(?:[ -]?\\(?[0-9]{1,4}\\)?){2,6}",
            "(?:\\([2-9][0-9]{2}\\) ?|[2-9][0-9]{2}[-. ])[2-9][0-9]{2}[-. ][0-9]{4}",
        ).map { Regex("(?<![0-9A-Za-z*.+-])(?:$it)(?![0-9A-Za-z*])") }
        val SERVICE = Regex("(?<![0-9A-Za-z.-])(?<![0-9]:)(?:95[0-9]{3}|96[0-9]{3,4}|100[0-9]{2}|12[0-9]{3})(?![0-9A-Za-z.:-]|元|块)")
        val CALL_WORDS = words("电话|手机|客服|热线|拨打|致电|联系|(?<![a-z])(?:call|tel|phone|mobile|hotline)")
        val NOT_A_PHONE = words("(?:单号|订单|编号|账号|帐号|流水号|卡号|票号|QQ|(?<![a-z])(?:order|tracking|id|no|ref|number|invoice))[^0-9A-Za-z]{0,6}$")
        val NUMBER = Regex("(?<![0-9])\\+?[0-9](?:[ ()-]{0,2}[0-9]){2,19}(?![0-9])")

        val PLACE_LABEL = words("(?<![A-Za-z机器件箱牙站])(?:(?:活动|集合|会议|演出|详细|收货|上课|面试|比赛)?(?:地址|地点)|会场|场馆|(?<![a-z] )(?:address|venue|location|where))(?:\\s?:|\\s?$| )")
        val PLACE_END = Regex("[;|。；]| {2,}")
        val NOT_A_PLACE = words("线上|线下|会议号|腾讯会议|钉钉|飞书|待定|另行通知|https?:|@|(?<![a-z])(?:online|zoom|teams|tba|tbd)(?![a-z])")
        const val ROADS = "(?:路|街|大道|巷|弄|胡同|道)\\s?(?:[0-9]{1,5}|[一二三四五六七八九十百]{1,5})\\s?(?:号(?!线)|弄)"
        val ROAD = Regex(ROADS)
        val STREET = Regex("[\\u4e00-\\u9fffA-Za-z0-9]{0,24}?[\\u4e00-\\u9fff]$ROADS(?:\\s?[\\u4e00-\\u9fffA-Za-z0-9-]{0,12}?(?:大厦|广场|中心|大楼|公寓|园区|小区|号楼|幢|栋|座|单元|层|楼|室|号))*")
        val STREET_EN = Regex("(?<![0-9A-Za-z])[0-9]{1,5} (?:[NSEW]\\.? )?(?:[A-Z0-9][A-Za-z0-9'-]* ){1,4}(?:Street|St|Avenue|Ave|Road|Rd|Boulevard|Blvd|Lane|Ln|Drive|Dr|Square|Sq|Place|Pl|Court|Ct|Highway|Hwy)(?![A-Za-z])")

        const val CODE_NAMES = "(?:取件|取货|提货|取票|取餐)[码号]|(?:快递|物流|运|订|单据?|票|预订|预约|确认)单?(?:编?号)|订单编?号|(?:tracking|order|booking|reservation|confirmation)\\s?(?:number|no\\.?|id|#)|(?:pick-?\\s?up|booking) code|(?:booking )?reference|pnr"
        /** "9400 1000 0000" is one number. In "8842 12月30日" the 12 is not part of it. */
        const val MORE_DIGITS = " [0-9]{1,6}(?![0-9A-Za-z:/.年月日号点时元-])"
        val CODE_LABEL = words("(?:$CODE_NAMES)\\s?(?:为|是|is)?\\s?[:#]?\\s?((?<![A-Za-z0-9])[A-Za-z0-9][A-Za-z0-9-]{2,29}(?:$MORE_DIGITS){0,8})(?![A-Za-z0-9-])(?!$MORE_DIGITS)")
        val CODE_LABEL_ALONE = words("(?:$CODE_NAMES)\\s?:?")
        val CODE = Regex("[A-Za-z0-9][A-Za-z0-9-]{2,29}")
        val PARCEL = Regex("(?<![A-Za-z0-9])(?:SF[0-9]{12,15}|JD[A-Z0-9]{11,15}|(?:YT|JT)[0-9]{13,15}|1Z[0-9A-Z]{16})(?![A-Za-z0-9])")
    }
}
