package app.enduring

import java.net.URI
import java.net.URISyntaxException

internal const val MAX_URL_LENGTH = 4096

internal fun requireHttpUrl(value: String, allowHttp: Boolean = true, allowFragment: Boolean = false): URI {
    val url = try {
        value.takeIf { it.length <= MAX_URL_LENGTH }?.let { URI(it.trim()) }
    } catch (_: URISyntaxException) {
        null
    }
    val permittedScheme = url?.scheme.equals("https", ignoreCase = true) ||
        (allowHttp && url?.scheme.equals("http", ignoreCase = true))
    if (url == null || !permittedScheme || url.host.isNullOrEmpty() ||
        url.rawUserInfo != null || (!allowFragment && url.rawFragment != null) ||
        url.toASCIIString().length > MAX_URL_LENGTH || (url.port != -1 && url.port !in 1..65535)
    ) {
        val schemes = if (allowHttp) "HTTP(S)" else "HTTPS"
        throw CalendarInputException("Enter a valid $schemes URL without a fragment or a username and password.")
    }
    return url
}

internal fun resolveHttpRedirect(current: URI, location: String?): URI {
    val target = location?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw CalendarInputException("The calendar server returned an invalid redirect.")
    try {
        val resolved = if (target.startsWith('?')) {
            current.toASCIIString().substringBefore('?') + target
        } else {
            current.resolve(target).toASCIIString()
        }
        return requireHttpUrl(resolved, allowHttp = current.scheme.equals("http", ignoreCase = true))
    } catch (_: IllegalArgumentException) {
        throw CalendarInputException("The calendar server returned an invalid redirect.")
    } catch (_: CalendarInputException) {
        throw CalendarInputException("The calendar server redirected to a URL this feed cannot use.")
    }
}
