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

    fun listDisplayText(): String {
        val base = text.trim()
        val rem = remainingTokensLabel()
        return if (!rem.isNullOrEmpty()) {
            if (base.isEmpty()) rem else "$base · $rem"
        } else {
            base
        }
    }

    companion object {
        private val TOKENS_LEFT_REGEX = Regex("\\(([\\d.,]+\\s*[KMBT]?)\\s*tokens?\\s*left\\)", RegexOption.IGNORE_CASE)
        private val FALLBACK_LEFT_REGEX = Regex("\\(([^)]*left[^)]*)\\)", RegexOption.IGNORE_CASE)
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
