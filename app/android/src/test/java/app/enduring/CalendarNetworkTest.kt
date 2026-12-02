package app.enduring

import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns
import org.junit.Assert.*
import org.junit.Test

class CalendarNetworkTest {
    @Test fun imageUrlsCannotSelectLocalOrAmbiguousDestinations() {
        val privateHosts = listOf("localhost.", "printer", "x.localhost", "router.local", "home.arpa",
            "0.0.0.0", "127.1", "2130706433", "0x7f000001", "0177.0.0.1", "192.168.1.1", "100.64.0.1",
            "224.0.0.1", "169.254.169.254", "[::1]", "[::ffff:127.0.0.1]", "[fd00::1]",
            "[fe80::1%25wlan0]", "[64:ff9b::7f00:1]", "[2002:7f00:0001::]", "[2001:db8::1]")
        for (host in privateHosts) {
            val feed = """[{"month":1,"day":1,"image":"http://$host/private?access=secret"}]"""
            val error = assertThrows(host, CalendarInputException::class.java) { parseCalendarFeed(feed) }
            assertFalse(error.message.orEmpty().contains("access="))
        }
    }

    @Test fun routingChecksEachReturnedAddressIncludingFreshDnsAnswers() {
        val public = InetAddress.getByName("93.184.216.34")
        val private = InetAddress.getByName("10.0.0.1")
        val answers = listOf(listOf(public), listOf(public, private), listOf(private)).iterator()
        val dns = PublicCalendarDns(object : Dns {
            override fun lookup(hostname: String) = answers.next()
        })
        assertEquals(listOf(public), dns.lookup("images.example.org"))
        assertThrows(UnknownHostException::class.java) { dns.lookup("images.example.org") }
        assertThrows(UnknownHostException::class.java) { dns.lookup("images.example.org") }
    }

    @Test fun literalRoutesAlsoCheckPublicAddressesAssignedToThePhone() {
        val own = InetAddress.getByName("93.184.216.34")
        val routing = PublicCalendarDns(Dns.SYSTEM) { address -> address == own }
        assertThrows(UnknownHostException::class.java) { routing.checkHost("93.184.216.34") }
    }

    @Test fun aSavedPublicOriginCannotResolveToTheLanOnRefresh() = kotlinx.coroutines.runBlocking {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val client = okhttp3.OkHttpClient.Builder().dns(object : Dns {
            override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1"))
        }).eventListener(object : okhttp3.EventListener() {
            override fun connectStart(call: okhttp3.Call, inetSocketAddress: java.net.InetSocketAddress, proxy: java.net.Proxy) {
                calls.incrementAndGet()
            }
        }).build()
        val result = runCatching {
            downloadCalendar(validateCalendarUrl("http://calendar.example.org/feed"), client, privatePeer = "")
        }
        assertTrue(result.exceptionOrNull() is CalendarInputException)
        assertEquals(0, calls.get())
    }

    @Test fun aRedirectOnTheSelectedOriginUsesTheFirstDnsAnswer() = kotlinx.coroutines.runBlocking {
        java.net.ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 2500
            val paths = mutableListOf<String>()
            val listener = kotlin.concurrent.thread {
                repeat(2) { hop ->
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        paths.add(reader.readLine().split(' ')[1])
                        while (!reader.readLine().isNullOrEmpty()) { }
                        val result = if (hop == 0) "302 Found\r\nLocation: /next\r\nContent-Length: 0" else "200 OK\r\nContent-Length: 2"
                        val body = if (hop == 0) "" else "[]"
                        socket.getOutputStream().write("HTTP/1.1 $result\r\nConnection: close\r\n\r\n$body".toByteArray())
                    }
                }
            }
            var lookups = 0
            val client = okhttp3.OkHttpClient.Builder().dns(object : Dns {
                override fun lookup(hostname: String) = listOf(InetAddress.getByName(if (++lookups == 1) "127.0.0.1" else "127.0.0.2"))
            }).build()
            val url = validateCalendarUrl("http://selfhosted.example.org:${server.localPort}/feed")
            val downloaded = downloadCalendar(url, client)
            listener.join(3000)
            assertEquals(listOf("/feed", "/next"), paths)
            assertEquals("127.0.0.1", downloaded.connectedPrivatePeer)
            assertEquals(1, lookups)
        }
    }

    @Test fun publicPrefixLanNeighborsAreBlockedForBothDnsAndLiteralRoutes() {
        val local = InetAddress.getByName("2001:4860:abcd:1::10")
        val neighbor = InetAddress.getByName("2001:4860:abcd:1::1")
        val routing = PublicCalendarDns(object : Dns {
            override fun lookup(hostname: String) = listOf(neighbor)
        }) { peer -> onLink(peer, local, 64) }
        assertThrows(UnknownHostException::class.java) { routing.checkHost(neighbor.hostAddress!!) }
        assertThrows(UnknownHostException::class.java) { routing.lookup("picture.example.org") }
        assertFalse(onLink(InetAddress.getByName("2001:4860:abcd:2::1"), local, 64))
        val v4 = InetAddress.getByName("93.184.216.33")
        assertTrue(onLink(InetAddress.getByName("93.184.216.34"), v4, 27))
        assertFalse(onLink(InetAddress.getByName("93.184.216.64"), v4, 27))
    }
}
