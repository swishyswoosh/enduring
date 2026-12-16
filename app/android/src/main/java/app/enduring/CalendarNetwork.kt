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
    return if (bytes.size == 4) isPublicIpv4(bytes) else isPublicIpv6(bytes)
}

private fun isPublicIpv4(bytes: ByteArray): Boolean {
    val first = bytes[0].toInt() and 0xff
    val second = bytes[1].toInt() and 0xff
    val third = bytes[2].toInt() and 0xff
    val sharedAddressSpace = first == 100 && second in 64..127
    val protocolAssignments = first == 192 && second == 0 && third == 0
    val relayAnycast = first == 192 && second == 88 && third == 99
    val benchmarkNetwork = first == 198 && second in 18..19
    val documentationNetwork =
        (first == 192 && second == 0 && third == 2) ||
            (first == 198 && second == 51 && third == 100) ||
            (first == 203 && second == 0 && third == 113)
    return first != 0 && first < 224 &&
        !sharedAddressSpace && !protocolAssignments && !relayAnycast && !benchmarkNetwork && !documentationNetwork
}

private fun isPublicIpv6(bytes: ByteArray): Boolean {
    val first = bytes[0].toInt() and 0xff
    val second = bytes[1].toInt() and 0xff
    val third = bytes[2].toInt() and 0xff
    val fourth = bytes[3].toInt() and 0xff
    val isIsatap = (bytes[8].toInt() and 0xfd) == 0 && bytes[9].toInt() == 0 &&
        bytes[10].toInt() == 0x5e && bytes[11].toInt() == -2
    val sixToFour = first == 0x20 && second == 2
    val protocolAssignments = first == 0x20 && second == 1 && third < 2
    val documentationNetwork =
        (first == 0x20 && second == 1 && third == 0xd && fourth == 0xb8) ||
            (first == 0x3f && second == 0xff && third < 0x10)
    return first in 0x20..0x3f && !isIsatap && !sixToFour && !protocolAssignments && !documentationNetwork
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

internal fun validateImageUrl(value: String): URI = requirePublicHost(requireHttpUrl(value))

internal sealed interface CalendarRoute {
    data object VerifyPeer : CalendarRoute
    data object PublicOnly : CalendarRoute
    data class SavedPeer(val address: String) : CalendarRoute
}

// Legacy public feeds stay on public routes. Legacy LAN feeds can verify a peer on refresh.
internal fun savedCalendarRoute(uri: URI, stored: CalendarRoute): CalendarRoute =
    if (stored == CalendarRoute.VerifyPeer && publicHost(uri.host, ::publicAddress)) CalendarRoute.PublicOnly else stored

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
    // A globally scoped address can still be on a directly connected subnet.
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
            // IP literals bypass OkHttp's DNS lookup, so check them in the interceptor.
            val request = chain.request()
            if (!request.cacheControl.onlyIfCached && !network.directRouteSelected(request.url.toUri())) throw blockedRoute()
            routing.checkHost(request.url.host)
            chain.proceed(request)
        }
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
}

// Reuse the origin's DNS answers for one feed download. The caller saves the connected LAN address
// after a successful check. Cross-origin redirects and images use separate route checks.
internal class CalendarOrigin(
    network: OkHttpClient,
    uri: URI,
    private val route: CalendarRoute,
) {
    private val host = uri.host.hostName()
    var confirmedRoute: CalendarRoute = CalendarRoute.PublicOnly
        private set

    private fun candidates(addresses: List<InetAddress>): List<InetAddress> {
        val public = addresses.filter { publicAddress(it) && !onLocalNetwork(it) }
        val allowed = when (route) {
            CalendarRoute.PublicOnly -> public
            CalendarRoute.VerifyPeer -> public.ifEmpty { addresses }
            is CalendarRoute.SavedPeer -> addresses.filter { it.hostAddress == route.address }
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
                confirmedRoute = peer.hostAddress?.takeIf { it.isNotEmpty() }?.let { CalendarRoute.SavedPeer(it) }
                    ?: CalendarRoute.PublicOnly
            }
            chain.proceed(chain.request())
        }.build()
}

internal fun URI.sameOrigin(other: URI): Boolean =
    scheme.equals(other.scheme, ignoreCase = true) && host.equals(other.host, ignoreCase = true) &&
        effectivePort() == other.effectivePort()

private fun URI.effectivePort(): Int = if (port != -1) port else if (scheme.equals("https", true)) 443 else 80
