package io.github.thawee.goodmiles.companion

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import org.junit.Assert.*
import org.junit.Test

class PhoneHealthTest {
    @Test fun startupIsMeasuredOnceAndReconnectIncludesOfflineWait() {
        val tracker = PhoneHealthTracker(100)
        assertNull(tracker.snapshot().startupMs)
        tracker.firstDraw(350)
        tracker.firstDraw(700)
        tracker.connecting(800)
        tracker.statusResult(false, 800, 900)
        tracker.statusResult(false, 2400, 2500)
        assertEquals(2, tracker.snapshot().consecutiveFailures)
        tracker.statusResult(true, 4000, 4200)
        val first = tracker.snapshot()
        assertEquals(250L, first.startupMs)
        assertEquals(3400L, first.reconnectMs)
        assertEquals(200L, first.requestMs)
        assertEquals(2, first.failedRequests)
        assertEquals(1, first.successfulRequests)
        assertEquals(0, first.consecutiveFailures)
        tracker.statusResult(true, 5000, 5100)
        assertEquals(3400L, tracker.snapshot().reconnectMs)
        tracker.statusResult(false, 6000, 6100)
        tracker.statusResult(true, 7600, 7700)
        assertEquals(1700L, tracker.snapshot().reconnectMs)
    }

    @Test fun crashHistoryRejectsMalformedFutureAndExpiredValuesAndRemainsBounded() {
        val now = 10L * 86400000
        assertEquals(listOf(now - 1, now), recentCrashTimes("junk,-1,0,1,${now + 1},${now - 1},$now", now))
        assertEquals(emptyList<Long>(), recentCrashTimes((now - 7L * 86400000).toString(), now))
        val recent = recentCrashTimes((1..100).map { now - it }.joinToString(","), now)
        assertEquals(MAX_RETAINED_CRASHES, recent.size)
        assertEquals(now - 1, recent.last())
    }

    @Test fun countsAreAnonymousBoundedAndOnlyAttachedToPairedStatusRequests() {
        val counts = PhoneHealthCounts(-7, 20_000, 3)
        assertEquals(mapOf("X-Goodmiles-Phone-Pending" to "0", "X-Goodmiles-Phone-Crashes" to "9999", "X-Goodmiles-Phone-Save-Failures" to "3"), counts.headers())
        assertEquals(2, PhoneHealthCounts(0, null, 0).headers().size)
        assertEquals(counts.headers(), CabinRemoteClient.statusHealthHeaders("http://127.0.0.1:5000/pairing-token/", counts))
        listOf("http://localhost/", "http://localhost/a/b/", "http://user@localhost/token/", "http://localhost/token/?q=secret", "http://localhost/token/#secret").forEach {
            assertTrue(CabinRemoteClient.statusHealthHeaders(it, counts).isEmpty())
        }
    }

    @Test fun headersReachOnlyOriginalStatusRouteAndRedirectIsNotFollowed() {
        val requests = mutableListOf<Pair<String, String?>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            synchronized(requests) { requests += exchange.requestURI.path to exchange.requestHeaders.getFirst("X-Goodmiles-Phone-Pending") }
            if (exchange.requestURI.path == "/token/api/status") {
                exchange.responseHeaders.add("Location", "/redirected")
                exchange.sendResponseHeaders(302, -1)
            } else exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}/token/"
            assertThrows(IOException::class.java) { CabinRemoteClient.fetchStatusWithRaw(base, PhoneHealthCounts(4, 1, 0)) }
            assertEquals(listOf("/token/api/status" to "4"), requests)
            CabinRemoteClient.fetchBackup(base)
            assertEquals("/token/api/backup" to null, requests.last())
        } finally { server.stop(0) }
    }

    @Test fun reportContainsOnlyMeasurementsAndStatesMeasurementLimits() {
        val snapshot = PhonePilotSnapshot(PhoneTimingSnapshot(450, 1200, 20, 4, 2, 0), 1, 2, 102400, 20971520, 104857600, 5242880, false)
        val report = snapshot.report()
        assertTrue(report.contains("Startup to first draw: 450ms"))
        assertTrue(report.contains("connect / reconnect: 1200ms"))
        assertTrue(report.contains("process PSS 100MB"))
        assertTrue(report.contains("1 in 24h · 2 in 7d"))
        assertTrue(report.contains("excludes system kills / ANRs"))
        assertFalse(report.contains("http"))
        assertFalse(report.contains("Exception"))
    }
}
