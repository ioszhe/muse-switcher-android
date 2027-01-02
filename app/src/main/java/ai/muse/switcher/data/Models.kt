package ai.muse.switcher.data

enum class AccountSite(val raw: String, val label: String) {
    MUSE("muse", "Muse"),
    GOOGLE("google", "Google"),
    MAIL("mail", "Mail");

    companion object {
        fun parse(raw: String?): AccountSite = when (raw.orEmpty().trim().lowercase()) {
            "google", "gemini", "gemini.google.com", "antigravity", "agy", "antigravity.google", "antigravity.google.com" -> GOOGLE
            "mail", "email", "generic", "other" -> MAIL
            else -> MUSE
        }
    }
}

enum class GoogleSubFilter(val label: String) {
    ALL("全部"),
    GEMINI("Gemini"),
    ANTIGRAVITY("AGY"),
    UNTAGGED("未细分")
}

enum class AccountSortMode(val label: String) {
    MANUAL("手动排序"),
    QUOTA_HIGH("剩余额度优先"),
    RESET_SOON("额度刷新优先"),
    RECENT_USED("最近使用")
}

data class Account(
    val email: String,
    val type: String = "cookie", // "cookie" | "link" | "oauth"
    val secret: String = "",
    val profileId: String = "",
    val lastUsed: Long = 0L,
    val updatedAt: Long = 0L,
    val name: String? = null,
    val createdBy: String? = null,
    val site: String = "",
    val homeUrl: String = "",
    val proxy: String = "",
    val googleApps: List<String> = emptyList(),
    val hasExplicitApps: Boolean = false,
    val password: String? = null,
    val clientId: String? = null,
    val refreshToken: String? = null
) {
    val displayName: String
        get() = if (!name.isNullOrBlank()) name else email
}

data class AppConfig(
    val keepAlive: Int = 2,
    val cookieDomains: List<String> = listOf("muse.ai", "meta.com")
)

data class QuotaInfo(
    val ok: Boolean = false,
    val plan: String = "",
    val text: String = "",
    val percent: Int? = null,
    val detail: String = "",
    val extra: String = "",
    val status: String = "",
    val source: String = "",
    val ts: Long = 0L,
    val error: String? = null
) {
    fun remainingTokensLabel(): String? {
        val raw = extra.trim()
        if (raw.isEmpty()) return null
        val m = TOKENS_LEFT_REGEX.find(raw)
        if (m != null) {
            val num = m.groupValues[1].replace(" ", "")
            return "剩${num} tokens"
        }
        val m2 = FALLBACK_LEFT_REGEX.find(raw)
        if (m2 != null) {
            val inner = m2.groupValues[1].trim()
            if (inner.isNotEmpty()) return inner
        }
        return null
    }

    fun weeklyResetMonthDay(): Pair<Int, Int>? {
        val raw = detail.trim()
        if (raw.isEmpty()) return null
        val lines = raw.split('\n').map { it.trim() }
        val weeklyLines = lines.filter {
            it.contains("weekly", ignoreCase = true) || it.contains("每周")
        }
        val target = when {
            weeklyLines.isNotEmpty() -> weeklyLines.joinToString(" ")
            raw.contains("当前用量") || raw.contains("当前已用") -> return null
            else -> raw
        }
        val en = EN_RESET_REGEX.find(target)
        if (en != null) {
            val m = MONTH_MAP[en.groupValues[1].lowercase()]
            val d = en.groupValues[2].toIntOrNull()
            if (m != null && d != null && d in 1..31) {
                return m to d
            }
        }
        val zh = ZH_RESET_REGEX.find(target)
        if (zh != null) {
            val m = zh.groupValues[1].toIntOrNull()
            val d = zh.groupValues[2].toIntOrNull()
            if (m != null && m in 1..12 && d != null && d in 1..31) {
                return m to d
            }
        }
        return null
    }

    fun weeklyResetLabel(): String? {
        val (m, d) = weeklyResetMonthDay() ?: return null
        return "${m}月${d}日"
    }

    fun weeklyResetDaysRemaining(): Int? {
        val (m, d) = weeklyResetMonthDay() ?: return null
        val today = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val year = today.get(java.util.Calendar.YEAR)
        fun makeCal(y: Int): java.util.Calendar = java.util.Calendar.getInstance().apply {
            set(y, m - 1, d, 0, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val msPerDay = 86_400_000L
        var diff = Math.round((makeCal(year).timeInMillis - today.timeInMillis).toDouble() / msPerDay).toInt()
        if (diff < -60) {
            diff = Math.round((makeCal(year + 1).timeInMillis - today.timeInMillis).toDouble() / msPerDay).toInt()
        }
        return diff
    }

    fun weeklyResetCountdownLabel(): String? {
        val diff = weeklyResetDaysRemaining() ?: return null
        return when {
            diff == 0 -> "今天"
            diff > 0 -> "剩${diff}天"
            else -> "待刷新"
        }
    }

    fun zhText(): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        return USED_EN_REGEX.replace(trimmed, "已用 $1%").replace("已使用", "已用")
    }

    fun listDisplayText(): String {
        var base = zhText()
        val reset = weeklyResetLabel()
        if (base.isNotEmpty() && !reset.isNullOrEmpty()) {
            base = base.replace("($reset)", "").replace("（$reset）", "").trim()
        }
        val rem = remainingTokensLabel()
        return if (!rem.isNullOrEmpty()) {
            if (base.isEmpty()) rem else "$base · $rem"
        } else {
            base
        }
    }

    companion object {
        private val USED_EN_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*%\\s*used\\b", RegexOption.IGNORE_CASE)
        private val TOKENS_LEFT_REGEX = Regex("\\(([\\d.,]+\\s*[KMBT]?)\\s*tokens?\\s*left\\)", RegexOption.IGNORE_CASE)
        private val FALLBACK_LEFT_REGEX = Regex("\\(([^)]*left[^)]*)\\)", RegexOption.IGNORE_CASE)
        private val EN_RESET_REGEX = Regex(
            "resets?(?:\\s+on)?\\s+(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\\s+(\\d{1,2})\\b",
            RegexOption.IGNORE_CASE
        )
        private val ZH_RESET_REGEX = Regex("(\\d{1,2})月(\\d{1,2})日")
        private val MONTH_MAP = mapOf(
            "jan" to 1, "january" to 1, "feb" to 2, "february" to 2, "mar" to 3, "march" to 3,
            "apr" to 4, "april" to 4, "may" to 5, "jun" to 6, "june" to 6,
            "jul" to 7, "july" to 7, "aug" to 8, "august" to 8, "sep" to 9, "sept" to 9, "september" to 9,
            "oct" to 10, "october" to 10, "nov" to 11, "november" to 11, "dec" to 12, "december" to 12
        )
    }
}

data class CookieItem(
    val name: String,
    val value: String,
    val domain: String = "muse.ai",
    val path: String = "/",
    val expires: Double = -1.0,
    val httpOnly: Boolean = false,
    val secure: Boolean = false,
    val sameSite: String? = null
)
