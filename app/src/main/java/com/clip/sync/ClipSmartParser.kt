package com.clip.sync

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

data class SmartExtract(
    val url: String? = null,
    val otp: String? = null,
    val email: String? = null,
    val phone: String? = null,
    val upi: String? = null,
    val ip: String? = null
)

object ClipSmartParser {
    private val URL_REGEX = Regex("""https?://[^\s<>"'\)\]]+""", RegexOption.IGNORE_CASE)
    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val UPI_REGEX = Regex("""(?<![A-Za-z0-9._%+-])([A-Za-z0-9._-]{2,64}@[a-zA-Z]{2,24})(?![A-Za-z0-9.-])""")
    private val IP_REGEX = Regex("""\b(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)(?::\d{1,5})?\b""")
    private val PHONE_REGEX = Regex("""(?<!\d)(?:\+?\d{1,3}[\s-]?)?(?:[6-9]\d{9}|\d{3}[\s-]\d{3}[\s-]\d{4})(?!\d)""")
    private val BASE64_TOKEN_REGEX = Regex("""^[A-Za-z0-9+/_-]{12,4096}={0,2}$""")

    private val PURE_OTP_REGEX = Regex("""^\d{4,8}$""")
    private val SPACED_OTP_REGEX = Regex("""^(\d{3})[-\s](\d{3})$""")
    private val GOOGLE_OTP_REGEX = Regex("""\bG-(\d{4,8})\b""")
    private val HASH_OR_LABEL_LINE_OTP = Regex("""^(?:<#>|#|:|-|\*)?\s*(\d{4,8}|\d{3}[-\s]\d{3})\s*$""")
    private val OTP_KEYWORD_REGEX = Regex(
        """(<#>|#|otp|code|verification|verify|pin|passcode|login|auth|security|one[\s-]?time|password|mpin|secret|token|confirm)""",
        RegexOption.IGNORE_CASE
    )
    private val CURRENCY_OR_AMOUNT_PREFIX = Regex(
        """(?:rs\.?|inr|₹|\$|usd|eur|amt|amount|bal|balance|a/c|acct|xx+)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val CANDIDATE_OTP_REGEX = Regex("""(?<!\d)(\d{4,8}|\d{3}[-\s]\d{3})(?!\d)""")

    private val TRACKING_PARAMS = setOf(
        "si", "igsh", "igshid", "fbclid", "gclid", "dclid", "msclkid",
        "mc_cid", "mc_eid", "ref", "ref_src", "ref_url", "feature",
        "share_id", "spm", "yclid", "_hsenc", "_hsmi"
    )

    fun analyze(text: String): SmartExtract {
        val url = extractUrl(text)
        val otp = extractOtp(text)
        val email = extractEmail(text)
        val phone = extractPhone(text, otp)
        val upi = extractUpi(text, email)
        val ip = IP_REGEX.find(text)?.value
        return SmartExtract(url = url, otp = otp, email = email, phone = phone, upi = upi, ip = ip)
    }

    fun extractUrl(text: String): String? = URL_REGEX.find(text.trim())?.value

    fun extractAllUrls(text: String): List<String> {
        return URL_REGEX.findAll(text).map { it.value }.distinct().toList()
    }

    fun prettyPrintJson(text: String): String? {
        val t = text.trim()
        if (t.length < 2 || t.length > 50_000) return null
        return try {
            when {
                t.startsWith("{") && t.endsWith("}") -> JSONObject(t).toString(2)
                t.startsWith("[") && t.endsWith("]") -> JSONArray(t).toString(2)
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun tryDecodeBase64(text: String): String? {
        val t = text.trim()
        if (!BASE64_TOKEN_REGEX.matches(t)) return null
        if (t.all { it.isDigit() } || t.all { it.isLetter() }) return null
        if (t.length % 4 == 1) return null
        return try {
            val normalized = t.replace('-', '+').replace('_', '/')
            val padded = when (normalized.length % 4) {
                2 -> "$normalized=="
                3 -> "$normalized="
                else -> normalized
            }
            val bytes = Base64.decode(padded, Base64.DEFAULT)
            if (bytes.isEmpty()) return null
            val decoded = String(bytes, Charsets.UTF_8)
            if (decoded == t || decoded.contains('\uFFFD')) return null
            val printable = decoded.count { ch ->
                ch == '\n' || ch == '\r' || ch == '\t' || (ch.code in 32..126) || Character.isLetterOrDigit(ch)
            }
            if (printable.toFloat() / decoded.length < 0.88f) return null
            decoded
        } catch (_: Exception) {
            null
        }
    }

    fun toTitleCase(text: String): String {
        val sb = StringBuilder(text.length)
        var capNext = true
        for (ch in text) {
            if (ch.isWhitespace() || ch == '-' || ch == '_') {
                sb.append(ch)
                capNext = true
            } else if (capNext) {
                sb.append(ch.uppercaseChar())
                capNext = false
            } else {
                sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
    }

    fun extractEmail(text: String): String? = EMAIL_REGEX.find(text)?.value

    fun extractUpi(text: String, email: String? = null): String? {
        for (m in UPI_REGEX.findAll(text)) {
            val cand = m.groupValues[1]
            if (email != null && email.startsWith(cand, ignoreCase = true)) continue
            return cand
        }
        return null
    }

    fun extractPhone(text: String, excludeOtp: String? = null): String? {
        val m = PHONE_REGEX.find(text)?.value?.trim() ?: return null
        val digits = m.filter { it.isDigit() }
        if (excludeOtp != null && digits == excludeOtp) return null
        return m
    }

    fun cleanUrlsInText(text: String): String {
        return URL_REGEX.replace(text) { match -> cleanSingleUrl(match.value) }
    }

    fun cleanSingleUrl(rawUrl: String): String {
        return try {
            val uri = Uri.parse(rawUrl)
            val names = uri.queryParameterNames
            if (names.isNullOrEmpty()) return rawUrl
            val builder = uri.buildUpon().clearQuery()
            var changed = false
            for (name in names) {
                val lower = name.lowercase()
                val isTracking = lower.startsWith("utm_") ||
                    lower in TRACKING_PARAMS ||
                    ((uri.host?.contains("x.com") == true || uri.host?.contains("twitter.com") == true) && (lower == "s" || lower == "t"))
                if (isTracking) {
                    changed = true
                } else {
                    for (v in uri.getQueryParameters(name)) {
                        builder.appendQueryParameter(name, v)
                    }
                }
            }
            if (changed) builder.build().toString() else rawUrl
        } catch (_: Exception) {
            rawUrl
        }
    }

    fun extractOtp(text: String): String? {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (normalized.isEmpty() || normalized.length > 600) return null

        // 1. Pure OTP (e.g. "482910" or "482-910" or "482 910")
        if (PURE_OTP_REGEX.matches(normalized)) return normalized
        SPACED_OTP_REGEX.matchEntire(normalized)?.let {
            return it.groupValues[1] + it.groupValues[2]
        }

        // 2. Google G-123456 format
        GOOGLE_OTP_REGEX.find(normalized)?.let {
            return it.groupValues[1]
        }

        val hasHint = OTP_KEYWORD_REGEX.containsMatchIn(normalized)
        val lines = normalized.lines().map { it.trim() }.filter { it.isNotEmpty() }

        // 3. Multi-line detection: standalone OTP line (especially right after '#' or '<#>' or keyword line)
        if (lines.size >= 2) {
            for (i in lines.indices) {
                val m = HASH_OR_LABEL_LINE_OTP.matchEntire(lines[i])
                if (m != null) {
                    val digits = m.groupValues[1].filter { it.isDigit() }
                    val prevHasHint = i > 0 && (lines[i - 1].contains("#") || OTP_KEYWORD_REGEX.containsMatchIn(lines[i - 1]))
                    val nextHasHint = i + 1 < lines.size && OTP_KEYWORD_REGEX.containsMatchIn(lines[i + 1])
                    if (prevHasHint || nextHasHint || hasHint) {
                        return digits
                    }
                }
            }
        }

        if (!hasHint) return null

        // 4. Inline OTP after removing URLs and checking currency/amount prefixes
        val withoutUrls = URL_REGEX.replace(normalized, " ")
        for (match in CANDIDATE_OTP_REGEX.findAll(withoutUrls)) {
            val start = match.range.first
            val prefixWindow = withoutUrls.substring(maxOf(0, start - 14), start)
            if (CURRENCY_OR_AMOUNT_PREFIX.containsMatchIn(prefixWindow)) continue
            val digits = match.groupValues[1].filter { it.isDigit() }
            // Skip plain years like 2024-2029 unless 5+ digits
            if (digits.length == 4 && digits.startsWith("202")) continue
            return digits
        }
        return null
    }
}
