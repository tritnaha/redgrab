package app.redgrab

import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom

/** What the app keeps of an Elgiganten Cloud sign-in. Tokens go to encrypted storage (see [Prefs]). */
interface CloudStore {
    var cloudAccess: String?
    var cloudAccessExp: Long
    var cloudRefresh: String?
    /** Where tokens are asked for, as the service's own configuration names it. */
    var cloudTokenUrl: String?
    /** The account's internal name in the file service (not an address): part of every file's path. */
    var cloudUser: String?
}

class CloudAuthException(message: String) : Exception(message)

/** One backup in the cloud's RedGrab folder. */
data class CloudFile(val name: String, val bytes: Long, val modified: String)

/**
 * Elgiganten Cloud (Sweden), which is Jottacloud under Elgiganten's name. Done as rclone does it (2026-12):
 * - Sign-in: OpenID Connect on cloud.elgiganten.se, realm "elgiganten", client "desktop", with PKCE; the page sends
 *   the browser to http://localhost:53682/ with a one-time code, read inside the sign-in screen's browser view only.
 * - The account's internal name: GET api.jottacloud.com/account/v1/customer → {username}.
 * - Files: jfs.jottacloud.com/jfs/{username}/Jotta/Archive/RedGrab/… (XML). A folder is made with POST ?mkDir=true;
 *   a file is read with GET ?mode=bin.
 * - Upload: POST api.jottacloud.com/files/v1/allocate {bytes, md5, created, modified, path: /jfs/Jotta/Archive/RedGrab/name}
 *   → {state, upload_url, resume_pos}; unless state is COMPLETED, the bytes go to upload_url.
 * The token is sent only to these hosts and to the upload address the service names in its reply (as rclone and
 * Duplicati do: it need not be under jottacloud.com), always over https.
 */
class ElgigantenCloud(private val store: CloudStore, private val http: OkHttpClient) {

    companion object {
        const val NAME = "Elgiganten Cloud"
        const val DOMAIN = "cloud.elgiganten.se"
        const val REALM = "elgiganten"
        const val CLIENT_ID = "desktop"
        const val SCOPES = "openid jotta-default offline_access"
        const val REDIRECT = "http://localhost:53682/"
        const val WELL_KNOWN = "https://$DOMAIN/auth/realms/$REALM/.well-known/openid-configuration"
        const val API = "https://api.jottacloud.com/"
        const val JFS = "https://jfs.jottacloud.com/jfs/"
        const val DEVICE = "Jotta"
        const val MOUNT = "Archive"
        const val FOLDER = "RedGrab"
        private val tokenLock = Any()

        fun isRedirect(url: String) = runCatching { url.toHttpUrl() }.getOrNull()?.let { it.scheme == "http" && it.host == "localhost" && it.port == 53682 } == true

        /** Hosts the sign-in pages may be on. */
        fun signInHost(host: String) = host == DOMAIN || host.endsWith(".elgiganten.se")

        /** Hosts that get the token: the file service's own. */
        fun tokenHost(url: HttpUrl) = url.isHttps && (url.host == "jottacloud.com" || url.host.endsWith(".jottacloud.com"))

        /** A random value for PKCE and for the sign-in's state. */
        fun random(): String = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })

        /** PKCE's challenge for [verifier]: base64url of its SHA-256, no padding. */
        fun challenge(verifier: String): String = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

        fun authorizeUrl(authEndpoint: String, state: String, verifier: String): String = authEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("client_id", CLIENT_ID).addQueryParameter("response_type", "code")
            .addQueryParameter("redirect_uri", REDIRECT).addQueryParameter("scope", SCOPES)
            .addQueryParameter("state", state).addQueryParameter("code_challenge", challenge(verifier))
            .addQueryParameter("code_challenge_method", "S256").build().toString()

        /** The upload's path as the allocate call wants it. */
        fun allocatePath(path: String) = "/jfs/$DEVICE/$MOUNT/$FOLDER/$path"

        /** Where a backup's files go in the RedGrab folder, each as itself; one copy of each, shared by every backup. */
        const val FILES = "files"

        /**
         * A place in the RedGrab folder the app reads or writes: a backup's list at the top, or a saved file under
         * "files" (named as a backup names it: one file, or one in "imported").
         */
        fun isAppPath(path: String) = isBackupName(path) || (path.startsWith("$FILES/") && Backup.target(path) != null)

        /**
         * Where the bytes go: the address the allocate reply names, whatever its host, over https only; one without a
         * host is on the service itself. Null when there is none.
         */
        fun uploadAddress(url: String): HttpUrl? = if (url.isBlank()) null else API.toHttpUrl().resolve(url.trim())?.takeIf { it.isHttps }

        /** RFC 3339, as the allocate call wants its times. */
        fun rfc3339(ms: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.ROOT)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(ms))

        fun allocateRequest(path: String, bytes: Long, md5: String, modifiedMs: Long): JSONObject = JSONObject()
            .put("bytes", bytes).put("md5", md5).put("path", allocatePath(path))
            .put("created", rfc3339(modifiedMs)).put("modified", rfc3339(modifiedMs))

        /**
         * The backups in a folder listing (the file service's XML): files that are complete and not deleted, and whose
         * name is a RedGrab backup's. Newest first by name (the name carries the date).
         */
        fun parseFolder(xml: String): List<CloudFile> = readFolder(xml).filter { isBackupName(it.name) }.sortedByDescending { it.name }

        /** Every complete, not deleted file in a folder listing. */
        fun readFolder(xml: String): List<CloudFile> {
            val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false; isExpandEntityReferences = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            }.newDocumentBuilder().parse(xml.byteInputStream())
            val root = doc.documentElement ?: return emptyList()
            val files = root.getElementsByTagName("files").let { if (it.length == 0) return emptyList() else it.item(0) as org.w3c.dom.Element }
            val out = ArrayList<CloudFile>()
            val kids = files.childNodes
            for (i in 0 until kids.length) {
                val f = kids.item(i) as? org.w3c.dom.Element ?: continue
                if (f.tagName != "file" || f.hasAttribute("deleted")) continue
                val name = f.getAttribute("name")
                fun child(tag: String) = f.getElementsByTagName(tag).item(0)?.textContent?.trim().orEmpty()
                val state = child("state")
                if (state.isNotEmpty() && state != "COMPLETED") continue
                if (name.isEmpty()) continue
                out += CloudFile(name, child("size").toLongOrNull() ?: 0, child("modified"))
            }
            return out
        }

        /** A name the app gives a backup: no folders, no dots in front, a zip. */
        fun isBackupName(name: String) = name.startsWith("RedGrab backup ") && name.endsWith(".zip") && '/' !in name && '\\' !in name && name.length <= 120

        /** The md5 of what [input] holds, as the upload asks for it (lowercase hex). [progress] gets the bytes read so far. */
        fun md5(input: InputStream, progress: (Long) -> Unit = {}): String {
            val d = MessageDigest.getInstance("MD5")
            input.use { val buf = ByteArray(1 shl 16); var read = 0L; while (true) { val n = it.read(buf); if (n < 0) break; d.update(buf, 0, n); read += n; progress(read) } }
            return d.digest().joinToString("") { "%02x".format(it) }
        }
    }

    val signedIn get() = store.cloudRefresh != null

    /** The sign-in's addresses, from the service's own configuration: (where you sign in, where tokens are asked for). */
    fun discover(): Pair<String, String> {
        val j = http.newCall(Request.Builder().url(WELL_KNOWN).build()).execute().use { r ->
            if (!r.isSuccessful) throw CloudAuthException("$NAME can't be reached (HTTP ${r.code}).")
            JSONObject(r.body?.string().orEmpty())
        }
        val auth = j.text("authorization_endpoint"); val token = j.text("token_endpoint")
        val ok = listOf(auth, token).all { u -> runCatching { u.toHttpUrl() }.getOrNull()?.let { it.isHttps && signInHost(it.host) } == true }
        if (!ok) throw CloudAuthException("$NAME's sign-in isn't where it should be.")
        return auth to token
    }

    private fun tokenRequest(url: String, form: FormBody): JSONObject {
        http.newCall(Request.Builder().url(url).post(form).build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            val j = runCatching { JSONObject(body) }.getOrNull()
            if (!r.isSuccessful || j == null || j.text("access_token").isEmpty()) {
                val why = j?.text("error")?.ifEmpty { null } ?: "HTTP ${r.code}"
                AppLog.w("$NAME token request failed: $why")
                if (why == "invalid_grant") throw CloudAuthException("Sign in to $NAME again.")
                throw CloudAuthException("$NAME sign-in failed ($why).")
            }
            return j
        }
    }

    private fun keep(j: JSONObject) {
        store.cloudAccess = j.text("access_token")
        store.cloudAccessExp = System.currentTimeMillis() / 1000 + j.optLong("expires_in", 300)
        j.text("refresh_token").takeIf { it.isNotEmpty() }?.let { store.cloudRefresh = it }
    }

    /** Finishes sign-in: the code from the redirect for tokens, then the account's internal name. */
    fun exchangeCode(tokenUrl: String, code: String, verifier: String) = synchronized(tokenLock) {
        val j = tokenRequest(tokenUrl, FormBody.Builder().add("grant_type", "authorization_code").add("code", code)
            .add("redirect_uri", REDIRECT).add("client_id", CLIENT_ID).add("code_verifier", verifier).build())
        if (j.text("refresh_token").isEmpty()) throw CloudAuthException("$NAME didn't return a lasting sign-in.")
        store.cloudTokenUrl = tokenUrl
        keep(j)
        store.cloudUser = customer()
    }

    private fun access(): String = synchronized(tokenLock) {
        store.cloudAccess?.takeIf { System.currentTimeMillis() / 1000 < store.cloudAccessExp - 60 }?.let { return it }
        val refresh = store.cloudRefresh ?: throw CloudAuthException("Sign in to $NAME first.")
        val url = store.cloudTokenUrl ?: throw CloudAuthException("Sign in to $NAME again.")
        keep(tokenRequest(url, FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refresh).add("client_id", CLIENT_ID).build()))
        store.cloudAccess!!
    }

    private fun authed(url: HttpUrl): Request.Builder {
        require(tokenHost(url)) { "not the file service" }
        return withToken(url)
    }

    private fun withToken(url: HttpUrl): Request.Builder {
        require(url.isHttps) { "not https" }
        return Request.Builder().url(url).header("Authorization", "Bearer ${access()}")
    }

    private fun fail(what: String, code: Int, body: String): Nothing {
        // The service's own words, in shape only: its XML or JSON error's message, never the request.
        val msg = Regex("<message>([^<]{1,120})</message>").find(body)?.groupValues?.get(1)
            ?: runCatching { JSONObject(body).text("message").take(120) }.getOrNull()?.ifEmpty { null }
        AppLog.w("$NAME: $what failed: HTTP $code${msg?.let { " ($it)" } ?: ""}")
        if (code == 401) throw CloudAuthException("Sign in to $NAME again.")
        throw java.io.IOException("$NAME: $what failed (HTTP $code)")
    }

    private fun customer(): String {
        val url = (API + "account/v1/customer").toHttpUrl()
        http.newCall(authed(url).build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) fail("reading the account", r.code, body)
            return JSONObject(body).text("username").ifEmpty { throw java.io.IOException("$NAME didn't name the account") }
        }
    }

    private fun user() = store.cloudUser ?: customer().also { store.cloudUser = it }

    /** A place in the RedGrab folder: [path] is empty for the folder itself, else names one under it ("files/imported"). */
    private fun folderUrl(path: String = ""): HttpUrl = JFS.toHttpUrl().newBuilder()
        .addPathSegment(user()).addPathSegment(DEVICE).addPathSegment(MOUNT).addPathSegment(FOLDER)
        .apply { path.split('/').filter { it.isNotEmpty() }.forEach { addPathSegment(it) } }.build()

    /** The backups in the cloud's RedGrab folder; none when the folder isn't there yet. */
    fun list(): List<CloudFile> = listing("")?.let(::parseFolder).orEmpty()

    /** The files already in [dir] ("files" or "files/imported"), by name; none when it isn't there yet. */
    fun files(dir: String): Map<String, CloudFile> {
        require(dir == FILES || dir == "$FILES/${Library.IMPORT_DIR}")
        return listing(dir)?.let(::readFolder).orEmpty().associateBy { it.name }
    }

    private fun listing(dir: String): String? {
        http.newCall(authed(folderUrl(dir)).build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (r.code == 404) return null
            if (!r.isSuccessful) fail("listing", r.code, body)
            return body
        }
    }

    private fun makeFolder() {
        val url = folderUrl().newBuilder().addQueryParameter("mkDir", "true").build()
        http.newCall(authed(url).post(ByteArray(0).toRequestBody()).build()).execute().use { r ->
            if (!r.isSuccessful) fail("making the folder", r.code, r.body?.string().orEmpty())
        }
    }

    /** Puts [file] in the cloud's RedGrab folder at [path]. [progress] gets the bytes sent so far. */
    fun upload(file: File, path: String, progress: (Long) -> Unit) =
        upload(path, file.length(), file.lastModified(), md5(file.inputStream()), { file.inputStream() }, progress)

    private var folderMade = false
    private var hostNoted = false

    /**
     * Puts [bytes] bytes read from [open] in the cloud's RedGrab folder at [path], straight from where they are: nothing
     * is copied on the phone. [md5] is theirs. What the cloud already holds is not sent again, and an upload cut short
     * goes on from where it stopped. [progress] gets the bytes sent so far.
     */
    fun upload(path: String, bytes: Long, modified: Long, md5: String, open: () -> InputStream, progress: (Long) -> Unit) {
        require(isAppPath(path))
        if (!folderMade) { makeFolder(); folderMade = true }
        val alloc = authed((API + "files/v1/allocate").toHttpUrl())
            .post(allocateRequest(path, bytes, md5, modified).toString().toRequestBody("application/json".toMediaType())).build()
        val (state, address, resume) = http.newCall(alloc).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) fail("starting the upload", r.code, body)
            val j = JSONObject(body)
            val to = uploadAddress(j.text("upload_url"))
            // What came back, in shape only: the state, the host, and the names of the fields when there is no address.
            if (to == null && j.text("state") != "COMPLETED")
                AppLog.w("$NAME: no upload address; state ${j.text("state").take(30)}, scheme ${j.text("upload_url").substringBefore(':', "none").take(10)}, fields ${j.keys().asSequence().sorted().joinToString(",").take(200)}")
            else if (to != null && !hostNoted) { hostNoted = true; AppLog.i("$NAME: uploads go to ${to.host}") }
            Triple(j.text("state"), to, j.optLong("resume_pos", 0).coerceIn(0, bytes))
        }
        if (state == "COMPLETED") { progress(bytes); return }
        val to = address ?: throw java.io.IOException("$NAME gave no upload address")
        val rest = bytes - resume
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = rest
            override fun writeTo(sink: BufferedSink) {
                open().use { input ->
                    input.skipNBytes(resume)
                    val buf = ByteArray(1 shl 16); var sent = resume
                    while (true) { val n = input.read(buf); if (n < 0) break; sink.write(buf, 0, n); sent += n; progress(sent) }
                }
            }
        }
        val req = withToken(to).post(body).apply { if (resume > 0) header("Range", "bytes=$resume-${bytes - 1}") }.build()
        // Uploads take as long as they take: no read time-out while the bytes go up.
        http.newBuilder().writeTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS).readTimeout(5, java.util.concurrent.TimeUnit.MINUTES).build()
            .newCall(req).execute().use { r -> if (!r.isSuccessful) fail("uploading", r.code, r.body?.string().orEmpty()) }
    }

    /** Writes [path] in the cloud's RedGrab folder (a backup's list, or a file under "files") to [out]. [progress] gets the bytes read so far. */
    fun download(path: String, out: OutputStream, progress: (Long) -> Unit) {
        require(isAppPath(path))
        val url = folderUrl(path).newBuilder().addQueryParameter("mode", "bin").build()
        http.newCall(authed(url).build()).execute().use { r ->
            if (!r.isSuccessful) fail("downloading", r.code, r.body?.string().orEmpty())
            r.body!!.byteStream().use { input ->
                val buf = ByteArray(1 shl 16); var got = 0L
                while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); got += n; progress(got) }
            }
        }
    }

    /** Forgets the sign-in on this phone. */
    fun signOut() { store.cloudAccess = null; store.cloudRefresh = null; store.cloudAccessExp = 0; store.cloudTokenUrl = null; store.cloudUser = null }
}
