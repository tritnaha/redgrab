package app.redgrab

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject

// The cloud's stand-in for the tests on the computer: no site is reached.

internal class Mem : CloudStore {
    override var cloudAccess: String? = "A"
    override var cloudAccessExp: Long = System.currentTimeMillis() / 1000 + 3600
    override var cloudRefresh: String? = "R"
    override var cloudTokenUrl: String? = null
    override var cloudUser: String? = "u1"
}

/** Keeps what it is sent, by path under Archive, and can go wrong in the ways that matter. */
internal class Stand(val folder: String = "RedGrab", val md5s: Boolean = true) {
    val held = LinkedHashMap<String, ByteArray>()
    val folders = LinkedHashSet<String>()
    val uploads = ArrayList<String>()
    val deleted = ArrayList<String>()
    var spoil: (String) -> Boolean = { false }
    var refuse: (String) -> Boolean = { false }
    var offline: (String) -> Boolean = { false }
    /** Called before a request is taken and once it is done: what throws here cuts it short at either point. */
    var gate: () -> Unit = {}
    /** As the service does it: what it is offered and holds at that place already isn't taken once more. [offered]: every file it was asked to take. */
    var knows = false
    val offered = ArrayList<String>()
    private var pending = ""

    private fun listing(dir: String): String {
        val files = held.filterKeys { it.substringBeforeLast('/', "") == dir }.map { (k, v) ->
            "<file name=\"${k.substringAfterLast('/').replace("&", "&amp;")}\"><currentRevision><state>COMPLETED</state><size>${v.size}</size>" +
                (if (md5s) "<md5>${ElgigantenCloud.md5(v.inputStream())}</md5>" else "") + "</currentRevision></file>" }
        val sub = (folders + held.keys).flatMap { p -> generateSequence(if (p in folders) p else p.substringBeforeLast('/', "")) { it.substringBeforeLast('/', "") }.takeWhile { it.isNotEmpty() } }.filter { it.isNotEmpty() && it.substringBeforeLast('/', "") == dir }.distinct()
        return "<folder><folders>" + sub.joinToString("") { "<folder name=\"${it.substringAfterLast('/').replace("&", "&amp;")}\"/>" } +
            "<folder name=\"gone\" deleted=\"x\"/></folders><files>" + files.joinToString("") + "</files></folder>"
    }

    val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        gate()
        val req = chain.request()
        val sent = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readByteArray() } ?: ByteArray(0)
        val path = req.url.pathSegments.drop(4).joinToString("/")
        val (code, text) = when {
            req.url.encodedPath == "/files/v1/allocate" -> {
                pending = JSONObject(String(sent)).getString("path").removePrefix("/jfs/Jotta/Archive/")
                if (offline(pending)) throw java.net.SocketException("cut")
                offered += pending
                if (refuse(pending)) 400 to "{}" else if (knows && held[pending]?.let { ElgigantenCloud.md5(it.inputStream()) } == JSONObject(String(sent)).getString("md5")) 200 to """{"state":"COMPLETED"}""" else 200 to """{"state":"INCOMPLETE","upload_url":"https://up.example.net/u","resume_pos":0}"""
            }
            req.url.host == "up.example.net" -> { uploads += pending; held[pending] = if (spoil(pending)) ByteArray(sent.size) else sent; 201 to "{}" }
            req.url.queryParameter("mkDir") == "true" -> { folders += path; 200 to "<folder/>" }
            req.url.queryParameter("dl") == "true" -> { check(req.method == "POST"); deleted += path; (if (held.remove(path) != null) 200 else 404) to "<file/>" }
            req.url.queryParameter("dlDir") == "true" -> { deleted += path; folders.removeIf { it == path || it.startsWith("$path/") }; held.keys.removeIf { it.startsWith("$path/") }; 200 to "<folder/>" }
            req.url.queryParameter("mode") == "bin" -> {
                if (offline(path)) throw java.net.SocketException("cut")
                gate()
                return@addInterceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(if (path in held) 200 else 404).message("x").body((held[path] ?: ByteArray(0)).toResponseBody(null)).build()
            }
            else -> 200 to listing(path)
        }
        gate()
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x").body(text.toResponseBody(null)).build()
    }.build()
    val cloud = ElgigantenCloud(Mem(), http, folder)
}
