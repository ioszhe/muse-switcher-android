package ai.muse.switcher.data

data class Account(
    val email: String,
    val type: String = "cookie", // "cookie" | "link" | "oauth"
    val secret: String = "",
    val profileId: String = "",
    val lastUsed: Long = 0L,
    val name: String? = null,
    val password: String? = null,
    val clientId: String? = null,
    val refreshToken: String? = null
) {
    val displayName: String
        get() = if (!name.isNullOrBlank()) name else email
}

data class AppConfig(
    val keepAlive: Int = 2
)

data class QuotaInfo(
    val ok: Boolean = false,
    val plan: String = "",
    val text: String = "",
    val percent: Int? = null,
    val detail: String = "",
    val extra: String = "",
    val status: String = "",
    val ts: Long = 0L,
    val error: String? = null
)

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
