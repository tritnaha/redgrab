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

/** The service answered, and said no to this one request. */
class CloudRefused(val code: Int, message: String) : java.io.IOException(message)

/** One file in a cloud folder. [md5] is the service's own checksum of what it holds; null when it names none. */
data class CloudFile(val name: String, val bytes: Long, val modified: String, val md5: String? = null)

/** What a cloud folder holds that matters here: the folders in it, and the backups. */
data class CloudFolder(val folders: List<String>, val backups: List<CloudFile>)

/**
 * Elgiganten Cloud (Sweden), which is Jottacloud under Elgiganten's name. Done as rclone does it (2026-12):
 * - Sign-in: OpenID Connect on cloud.elgiganten.se, realm "elgiganten", client "desktop", with PKCE; the page sends
 *   the browser to http://localhost:53682/ with a one-time code, read inside the sign-in screen's browser view only.
 * - The account's internal name: GET api.jottacloud.com/account/v1/customer → {username}.
 * - Files: jfs.jottacloud.com/jfs/{username}/Jotta/Archive/RedGrab/… (XML). A folder is made with POST ?mkDir=true;
 *   a file is read with GET ?mode=bin.
 * - Upload: POST api.jottacloud.com/files/v1/allocate {bytes, md5, created, modified, path: /jfs/Jotta/Archive/RedGrab/name}
 *   → {state, upload_url, resume_pos}; unless state is COMPLETED, the bytes go to upload_url.
 * - Checksums: a folder's listing names each file's MD5 (currentRevision/md5), so what arrived can be checked.
 * [folder] is where the backups are kept, under Archive ("RedGrab" unless another was chosen).
 * The token is sent only to these hosts and to the upload address the service names in its reply (as rclone and
 * Duplicati do: it need not be under jottacloud.com), always over https.
 */
class ElgigantenCloud(private val store: CloudStore, private val http: OkHttpClient, val folder: String = FOLDER) {

    init { require(isFolder(folder) || folder.isEmpty()) { "not a folder" } }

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
        fun allocatePath(path: String, folder: String = FOLDER) = "/jfs/$DEVICE/$MOUNT/" + (if (folder.isEmpty()) "" else "$folder/") + path

        /** A folder under Archive, as "Backups/Phone": every part a name, none that leads elsewhere. */
        fun isFolder(path: String) = path.length in 1..300 && path.split('/').all { it.isNotBlank() && it != "." && it != ".." && '\\' !in it }

        /** A name a new folder may have. */
        fun isFolderName(name: String) = name.length in 1..80 && name == name.trim() && !name.startsWith(".") && !name.endsWith(".") &&
            name.none { it in "/\\:*?\"<>|" || it < ' ' }

        /** The folder as it is shown: "Archive / RedGrab". */
        fun shown(folder: String) = (listOf(MOUNT) + folder.split('/').filter { it.isNotEmpty() }).joinToString(" / ")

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

        fun allocateRequest(path: String, bytes: Long, md5: String, modifiedMs: Long, folder: String = FOLDER): JSONObject = JSONObject()
            .put("bytes", bytes).put("md5", md5).put("path", allocatePath(path, folder))
            .put("created", rfc3339(modifiedMs)).put("modified", rfc3339(modifiedMs))

        /**
         * The backups in a folder listing (the file service's XML): files that are complete and not deleted, and whose
         * name is a RedGrab backup's. Newest first by name (the name carries the date).
         */
        fun parseFolder(xml: String): List<CloudFile> = readFolder(xml).filter { isBackupName(it.name) }.sortedByDescending { it.name }

        private fun rootOf(xml: String): org.w3c.dom.Element? = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false; isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }.newDocumentBuilder().parse(xml.byteInputStream()).documentElement

        /** The [item]s in the listing's own [group] (not in one further down), without those that were deleted. */
        private fun entries(xml: String, group: String, item: String): List<org.w3c.dom.Element> {
            fun kids(e: org.w3c.dom.Element) = (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? org.w3c.dom.Element }
            return kids(rootOf(xml) ?: return emptyList()).filter { it.tagName == group }.flatMap(::kids)
                .filter { it.tagName == item && !it.hasAttribute("deleted") && it.getAttribute("name").isNotEmpty() }
        }

        /** The folders in a folder listing, by name. */
        fun readFolders(xml: String): List<String> = entries(xml, "folders", "folder").map { it.getAttribute("name") }
            .filter(::isFolder).sortedWith(String.CASE_INSENSITIVE_ORDER)

        /** Every complete, not deleted file in a folder listing. */
        fun readFolder(xml: String): List<CloudFile> = entries(xml, "files", "file").mapNotNull { f ->
            fun child(tag: String) = f.getElementsByTagName(tag).item(0)?.textContent?.trim().orEmpty()
            val state = child("state")
            if (state.isNotEmpty() && state != "COMPLETED") null
            else CloudFile(f.getAttribute("name"), child("size").toLongOrNull() ?: 0, child("modified"),
                child("md5").lowercase().takeIf { m -> m.length == 32 && m.all { it in "0123456789abcdef" } })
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
        // Busy or broken for the moment: worth another try. Anything else is an answer.
        if (code == 408 || code == 429 || (code in 500..599 && code != 507)) throw java.io.IOException("$NAME: $what failed (HTTP $code)")
        throw CloudRefused(code, "$NAME: $what failed (HTTP $code)")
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

    /** A place under Archive: [dir] is a folder there, [path] what is in it ("files/imported"); either may be empty. */
    private fun placeUrl(dir: String, path: String = ""): HttpUrl = JFS.toHttpUrl().newBuilder()
        .addPathSegment(user()).addPathSegment(DEVICE).addPathSegment(MOUNT)
        .apply { (dir.split('/') + path.split('/')).filter { it.isNotEmpty() }.forEach { addPathSegment(it) } }.build()

    /** The backups in the backup folder; none when the folder isn't there yet. */
    fun list(): List<CloudFile> = listing(placeUrl(folder))?.let(::parseFolder).orEmpty()

    /** What the cloud has in the folders that [paths] (below "files") are in, by path. One listing per folder. */
    fun held(paths: Collection<String>): Map<String, CloudFile> = (paths.mapTo(sortedSetOf("")) { it.substringBeforeLast('/', "") })
        .flatMap { dir -> files(if (dir.isEmpty()) FILES else "$FILES/$dir").map { (name, f) -> (if (dir.isEmpty()) name else "$dir/$name") to f } }.toMap()

    /** The files already in [dir] ("files", "files/imported" or a folder in there), by name; none when it isn't there yet. */
    fun files(dir: String): Map<String, CloudFile> {
        require(dir == FILES || Backup.target("$dir/a.mp4") != null)
        return listing(placeUrl(folder, dir))?.let(::readFolder).orEmpty().associateBy { it.name }
    }

    /** What is in [dir] under Archive (empty = Archive itself), to choose a folder or a backup; null when it isn't there. */
    fun browse(dir: String): CloudFolder? {
        require(dir.isEmpty() || isFolder(dir))
        val xml = listing(placeUrl(dir)) ?: return null
        val backups = parseFolder(xml)
        // Next to backups, "files" is where theirs are: not a folder to go into.
        return CloudFolder(readFolders(xml).filter { backups.isEmpty() || it != FILES }, backups)
    }

    private fun listing(url: HttpUrl): String? {
        http.newCall(authed(url).build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (r.code == 404) return null
            if (!r.isSuccessful) fail("listing", r.code, body)
            return body
        }
    }

    /** Makes [dir] under Archive; one that is there already stays as it is. */
    fun makeFolder(dir: String = folder) {
        if (dir.isEmpty()) return
        require(isFolder(dir))
        val url = placeUrl(dir).newBuilder().addQueryParameter("mkDir", "true").build()
        http.newCall(authed(url).post(ByteArray(0).toRequestBody()).build()).execute().use { r ->
            if (!r.isSuccessful) fail("making the folder", r.code, r.body?.string().orEmpty())
        }
    }

    /** Ends whatever is being sent or fetched right now. */
    fun cancelAll() = http.dispatcher.cancelAll()

    /** Puts [file] in the backup folder at [path]. [progress] gets the bytes sent so far. */
    fun upload(file: File, path: String, progress: (Long) -> Unit) =
        upload(path, file.length(), file.lastModified(), md5(file.inputStream()), { file.inputStream() }, progress)

    private var folderMade = false
    private var hostNoted = false

    /**
     * Puts [bytes] bytes read from [open] in the backup folder at [path], straight from where they are: nothing
     * is copied on the phone. [md5] is theirs. What the cloud already holds is not sent again, and an upload cut short
     * goes on from where it stopped. [progress] gets the bytes sent so far.
     */
    fun upload(path: String, bytes: Long, modified: Long, md5: String, open: () -> InputStream, progress: (Long) -> Unit) {
        require(isAppPath(path))
        if (!folderMade) { makeFolder(); folderMade = true }
        val alloc = authed((API + "files/v1/allocate").toHttpUrl())
            .post(allocateRequest(path, bytes, md5, modified, folder).toString().toRequestBody("application/json".toMediaType())).build()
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

    /** The request that reads [path] in the backup folder, signed in; the player adds from where on. */
    fun reading(path: String): Request {
        require(isAppPath(path))
        return authed(placeUrl(folder, path).newBuilder().addQueryParameter("mode", "bin").build()).build()
    }

    /** What makes the requests, for the player ([CloudSource]). */
    internal val calls: OkHttpClient get() = http

    /** Writes [path] in the backup folder (a backup's list, or a file under "files") to [out]. [progress] gets the bytes read so far. */
    fun download(path: String, out: OutputStream, progress: (Long) -> Unit) {
        http.newCall(reading(path)).execute().use { r ->
            if (!r.isSuccessful) fail("downloading", r.code, r.body?.string().orEmpty())
            r.body!!.byteStream().use { input ->
                val buf = ByteArray(1 shl 16); var got = 0L
                while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); got += n; progress(got) }
            }
        }
    }

    /** Forgets the sign-in on this phone. */
    /** The account and folder this speaks to, as [CloudHas] marks them. */
    fun place(): String = CloudHas.place(user(), folder)

    fun signOut() { store.cloudAccess = null; store.cloudRefresh = null; store.cloudAccessExp = 0; store.cloudTokenUrl = null; store.cloudUser = null }
}
