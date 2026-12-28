package app.redgrab

import org.junit.rules.ExternalResource

/**
 * For tests that draw the online screens: whatever they would fetch goes to a closed door on this computer, never to a site. By these
 * settings, which are asked for at every request: another ProxySelector would stay for good in a client that is made meanwhile.
 */
class NoRoute : ExternalResource() {
    private val keys = listOf("http.proxyHost" to "127.0.0.1", "http.proxyPort" to "9", "https.proxyHost" to "127.0.0.1", "https.proxyPort" to "9")
    private var before = emptyList<Pair<String, String?>>()
    public override fun before() { before = keys.map { (k, v) -> k to System.setProperty(k, v) } }
    public override fun after() = before.forEach { (k, v) -> if (v == null) System.clearProperty(k) else System.setProperty(k, v) }
}
