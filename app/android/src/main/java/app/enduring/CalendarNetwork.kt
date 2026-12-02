package app.enduring

import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.URI
import java.net.UnknownHostException
import java.util.Locale
import okhttp3.Dns
import okhttp3.OkHttpClient

private val numericHost = Regex("""(?:[0-9]+|0x[0-9a-f]+)(?:\.(?:[0-9]+|0x[0-9a-f]+))*""")
private fun blockedRoute() = UnknownHostException("The destination address is unavailable.")
private fun String.hostName() = removeSurrounding("[", "]").removeSuffix(".").lowercase(Locale.ROOT)

private fun literalAddress(host: String): InetAddress? {
    if (':' in host) {
        if ('%' in host) throw blockedRoute()
        // A colon denotes a numeric IPv6 address, not a hostname to resolve.
        return InetAddress.getByName(host)
    }
    if (!numericHost.matches(host)) return null
    // Resolvers disagree on shorthand, hexadecimal and leading zeroes.
    val parts = host.split('.')
    if (parts.size != 4 || parts.any { (it.length > 1 && it.startsWith('0')) || it.toIntOrNull() !in 0..255 }) {
        throw blockedRoute()
    }
    return InetAddress.getByAddress(parts.map { it.toInt().toByte() }.toByteArray())
}

private fun localName(host: String) = '.' !in host || host.endsWith(".localhost") || host.endsWith(".local") ||
    host.endsWith(".localdomain") || host.endsWith(".internal") || host.endsWith(".lan") ||
    host == "home.arpa" || host.endsWith(".home.arpa")

private fun publicAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress) return false
    val bytes = address.address
    val first = bytes[0].toInt() and 255
    val second = bytes[1].toInt() and 255
    val third = bytes[2].toInt() and 255
    if (bytes.size == 4) {
        return first != 0 && first < 224 &&
            !(first == 100 && second in 64..127) &&
            !(first == 192 && (second == 0 && (third == 0 || third == 2) || second == 88 && third == 99)) &&
            !(first == 198 && (second in 18..19 || second == 51 && third == 100)) &&
            !(first == 203 && second == 0 && third == 113)
    }
    // Global unicast, excluding transition tunnels, documentation and protocol assignments.
    val fourth = bytes[3].toInt() and 255
    val isIsatap = (bytes[8].toInt() and 0xfd) == 0 && bytes[9].toInt() == 0 &&
        bytes[10].toInt() == 0x5e && bytes[11].toInt() == -2
    return first in 0x20..0x3f && !isIsatap &&
        !(first == 0x20 && (second == 2 || second == 1 && (third < 2 || third == 0xd && fourth == 0xb8))) &&
        !(first == 0x3f && second == 0xff && third < 0x10)
}

private fun publicHost(hostname: String, accepts: (InetAddress) -> Boolean): Boolean {
    val host = hostname.hostName()
    val literal = try { literalAddress(host) } catch (_: UnknownHostException) { return false }
    return if (literal == null) !localName(host) else accepts(literal)
}

internal fun requirePublicHost(uri: URI): URI {
    if (!publicHost(uri.host, ::publicAddress)) throw CalendarInputException("This URL must point to a public internet address.")
    return uri
}

internal fun validateImageUrl(value: String): URI = requirePublicHost(validateCalendarUrl(value))

// Existing private LAN URLs remain usable on upgrade. An owner can save a split-DNS name
// again to authorize its current private peer. A public name never silently gains LAN access.
internal fun savedOriginAddress(uri: URI, stored: String?): String? =
    stored ?: if (publicHost(uri.host, ::publicAddress)) "" else null

private fun OkHttpClient.directRouteSelected(uri: URI): Boolean {
    val configured = proxy ?: proxySelector.select(uri)?.firstOrNull()
    return configured == null || configured.type() == Proxy.Type.DIRECT
}

internal fun onLink(peer: InetAddress, local: InetAddress, prefixBits: Int): Boolean {
    val remoteBytes = peer.address
    val localBytes = local.address
    if (remoteBytes.size != localBytes.size || prefixBits !in 1..(localBytes.size * 8)) return false
    val whole = prefixBits / 8
    for (i in 0 until whole) if (remoteBytes[i] != localBytes[i]) return false
    val remaining = prefixBits % 8
    if (remaining == 0) return true
    val mask = 0xff shl (8 - remaining)
    return (remoteBytes[whole].toInt() xor localBytes[whole].toInt()) and mask == 0
}

private fun onLocalNetwork(address: InetAddress): Boolean {
    if (NetworkInterface.getByInetAddress(address) != null) return true
    // A home router or neighbor can have a globally scoped address on the phone's own subnet.
    val interfaces = NetworkInterface.getNetworkInterfaces() ?: throw blockedRoute()
    return interfaces.asSequence().any { network ->
        network.interfaceAddresses.any { onLink(address, it.address ?: throw blockedRoute(), it.networkPrefixLength.toInt()) }
    }
}

internal class PublicCalendarDns(
    private val resolver: Dns,
    private val localNetwork: (InetAddress) -> Boolean = ::onLocalNetwork,
) : Dns {
    private fun allowed(address: InetAddress) = publicAddress(address) && !localNetwork(address)

    fun checkHost(hostname: String) {
        if (!publicHost(hostname, ::allowed)) throw blockedRoute()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        checkHost(hostname)
        val addresses = resolver.lookup(hostname)
        if (addresses.isEmpty() || !addresses.all(::allowed)) throw blockedRoute()
        return addresses
    }
}

internal fun OkHttpClient.forPublicDestinations(): OkHttpClient {
    val routing = PublicCalendarDns(dns)
    val network = this
    return newBuilder()
        .proxy(Proxy.NO_PROXY) // A proxy could resolve the destination independently of the checked addresses.
        .dns(routing)
        .addInterceptor { chain ->
            // OkHttp bypasses DNS for numeric URLs, including globally scoped IPs assigned to the phone.
            val request = chain.request()
            if (!request.cacheControl.onlyIfCached && !network.directRouteSelected(request.url.toUri())) throw blockedRoute()
            routing.checkHost(request.url.host)
            chain.proceed(request)
        }
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
}

// A user-entered feed can be hosted on a LAN. Keep the origin's DNS answers for this download,
// and remember the actual private peer only after a successful import. Subresources never inherit it.
internal class CalendarOrigin(
    network: OkHttpClient,
    uri: URI,
    private val privatePeer: String?,
) {
    private val host = uri.host.hostName()
    var connectedPrivatePeer = ""
        private set

    private fun candidates(addresses: List<InetAddress>): List<InetAddress> {
        val public = addresses.filter { publicAddress(it) && !onLocalNetwork(it) }
        val allowed = when (privatePeer) {
            "" -> public
            null -> public.ifEmpty { addresses }
            else -> addresses.filter { it.hostAddress == privatePeer }
        }
        if (allowed.isEmpty()) throw blockedRoute()
        return allowed
    }

    private val answers by lazy { candidates(network.dns.lookup(host)) }
    val client: OkHttpClient = network.newBuilder()
        .proxy(network.proxy ?: Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                if (hostname.hostName() != host) throw blockedRoute()
                return answers
            }
        })
        .addInterceptor { chain ->
            if (network.proxy == null && !network.directRouteSelected(chain.request().url.toUri())) throw blockedRoute()
            literalAddress(host)?.let { candidates(listOf(it)) }
            chain.proceed(chain.request())
        }
        .addNetworkInterceptor { chain ->
            val route = checkNotNull(chain.connection()).route()
            val peer = route.socketAddress.address
            if (route.proxy.type() == Proxy.Type.DIRECT && (!publicAddress(peer) || onLocalNetwork(peer))) {
                connectedPrivatePeer = peer.hostAddress.orEmpty()
            }
            chain.proceed(chain.request())
        }.build()
}

internal fun URI.sameOrigin(other: URI): Boolean =
    scheme.equals(other.scheme, ignoreCase = true) && host.equals(other.host, ignoreCase = true) &&
        effectivePort() == other.effectivePort()

private fun URI.effectivePort(): Int = if (port != -1) port else if (scheme.equals("https", true)) 443 else 80
