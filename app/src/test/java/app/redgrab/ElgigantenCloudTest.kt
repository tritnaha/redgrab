package app.redgrab

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Elgiganten Cloud as the app speaks to it, against canned replies shaped as rclone's Jottacloud code reads them
 * (backend/jottacloud, 2026-12): no site is reached.
 */
class ElgigantenCloudTest {

    private class Mem : CloudStore {
        override var cloudAccess: String? = null
        override var cloudAccessExp: Long = 0
        override var cloudRefresh: String? = null
        override var cloudTokenUrl: String? = null
        override var cloudUser: String? = null
    }

    private data class Seen(val method: String, val url: String, val auth: String?, val body: String)

    private fun client(seen: MutableList<Seen>, answer: (Request, String) -> Pair<Int, String>): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val body = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
        seen += Seen(req.method, req.url.toString(), req.header("Authorization"), body)
        val (code, text) = answer(req, body)
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .body(text.toResponseBody("text/plain".toMediaType())).build()
    }.build()

    private val folderXml = """<?xml version="1.0" encoding="UTF-8"?>
        <folder name="RedGrab" time="2026-12-22-T10:00:00Z" host="dn-1">
          <path xml:space="preserve">/u1/Jotta/Archive</path>
          <folders><folder name="other"/></folders>
          <files>
            <file name="RedGrab backup 2026-12-20 links.zip" uuid="a"><currentRevision><number>1</number><state>COMPLETED</state>
              <modified>2026-12-20-T10:00:00Z</modified><size>2048</size><md5>00</md5></currentRevision></file>
            <file name="RedGrab backup 2026-12-22 with files.zip" uuid="b"><currentRevision><number>1</number><state>COMPLETED</state>
              <modified>2026-12-22-T10:00:00Z</modified><size>96000</size><md5>00</md5></currentRevision></file>
            <file name="RedGrab backup 2026-12-21 links.zip" uuid="c"><currentRevision><number>1</number><state>INCOMPLETE</state><size>10</size></currentRevision></file>
            <file name="RedGrab backup 2026-12-19 links.zip" uuid="d" deleted="2026-12-21-T10:00:00Z"><currentRevision><state>COMPLETED</state><size>10</size></currentRevision></file>
            <file name="holiday.jpg" uuid="e"><currentRevision><state>COMPLETED</state><size>10</size></currentRevision></file>
          </files>
          <metadata first="" max="" total="6" num_folders="1" num_files="5"/>
        </folder>"""

    @Test fun theFolderListsCompleteBackupsOnlyNewestFirst() {
        val files = ElgigantenCloud.parseFolder(folderXml)
        assertEquals(listOf("RedGrab backup 2026-12-22 with files.zip", "RedGrab backup 2026-12-20 links.zip"), files.map { it.name })
        assertEquals(96000L, files[0].bytes)
        assertEquals(emptyList<CloudFile>(), ElgigantenCloud.parseFolder("""<folder name="RedGrab"><folders/></folder>"""))
        // A listing that tries to pull in other files is not read.
        val sneaky = """<?xml version="1.0"?><!DOCTYPE folder [<!ENTITY x SYSTEM "file:///etc/hostname">]><folder><files><file name="RedGrab backup &x;.zip"/></files></folder>"""
        assertTrue(runCatching { ElgigantenCloud.parseFolder(sneaky) }.getOrNull().orEmpty().isEmpty())
    }

    @Test fun signInAddressesAndChecks() {
        assertTrue(ElgigantenCloud.isRedirect("http://localhost:53682/?state=s&code=c"))
        assertFalse(ElgigantenCloud.isRedirect("http://localhost:8080/?code=c"))
        assertFalse(ElgigantenCloud.isRedirect("https://localhost:53682/?code=c"))
        assertFalse(ElgigantenCloud.isRedirect("http://evil.example/localhost:53682/"))
        assertTrue(ElgigantenCloud.signInHost("cloud.elgiganten.se"))
        assertFalse(ElgigantenCloud.signInHost("elgiganten.se.evil.example"))
        // PKCE S256, worked out the same way by Python's hashlib for this verifier.
        assertEquals("HmUcF4HCgxM_9uq-KVX-svkv8OAlxlr1Itp1ZXfIV2A", ElgigantenCloud.challenge("dBjftJeZ4CVP-mJ92R9pKD2AStHQVwfSNSNbSgrTmmG"))
        val a = ElgigantenCloud.authorizeUrl("https://cloud.elgiganten.se/auth/realms/elgiganten/protocol/openid-connect/auth", "st", "ver")
        listOf("client_id=desktop", "response_type=code", "redirect_uri=http%3A%2F%2Flocalhost%3A53682%2F", "state=st", "code_challenge_method=S256", "scope=openid%20jotta-default%20offline_access")
            .forEach { assertTrue("$it in $a", it in a) }
        assertTrue(ElgigantenCloud.random().length >= 43)
        assertTrue(ElgigantenCloud.isBackupName("RedGrab backup 2026-12-22 links.zip"))
        assertFalse(ElgigantenCloud.isBackupName("RedGrab backup a/../x.zip"))
        assertFalse(ElgigantenCloud.isBackupName("notes.zip"))
    }

    @Test fun aBackupIsAllocatedThenSentAndTheTokenOnlyGoesToTheFileService() {
        val store = Mem().apply { cloudRefresh = "R1"; cloudTokenUrl = "https://cloud.elgiganten.se/auth/realms/elgiganten/protocol/openid-connect/token" }
        val seen = mutableListOf<Seen>()
        var uploaded = ""
        val http = client(seen) { req, body ->
            val u = req.url
            when {
                u.encodedPath.endsWith("/openid-connect/token") -> 200 to JSONObject().put("access_token", "A1").put("expires_in", 300).put("refresh_token", "R2").toString()
                u.host == "api.jottacloud.com" && u.encodedPath == "/account/v1/customer" -> 200 to """{"username":"u1"}"""
                u.host == "jfs.jottacloud.com" && u.queryParameter("mkDir") == "true" -> 200 to """<folder name="RedGrab"/>"""
                u.encodedPath == "/files/v1/allocate" -> 200 to """{"name":"x","state":"INCOMPLETE","upload_url":"https://up.jottacloud.com/files/v1/upload/abc","resume_pos":0}"""
                u.host == "up.jottacloud.com" -> { uploaded = body; 201 to """{"bytes":5}""" }
                else -> 404 to "<error><code>404</code><message>no.jotta.backup.errors.NoSuchPathException</message></error>"
            }
        }
        val file = File.createTempFile("cloud", ".zip").apply { writeText("hello"); deleteOnExit() }
        var last = 0L
        ElgigantenCloud(store, http).upload(file, "RedGrab backup 2026-12-22 links.zip") { last = it }

        assertEquals("hello", uploaded); assertEquals(5L, last)
        // Renewed with the lasting sign-in, and the new one kept.
        val token = seen.first { it.url.contains("openid-connect/token") }
        assertTrue("grant_type=refresh_token" in token.body && "refresh_token=R1" in token.body && "client_id=desktop" in token.body)
        assertNull(token.auth)
        assertEquals("R2", store.cloudRefresh); assertEquals("A1", store.cloudAccess); assertEquals("u1", store.cloudUser)
        // The folder is made under the account's name, the allocate call names the file's place, size and checksum.
        assertTrue(seen.any { it.method == "POST" && it.url == "https://jfs.jottacloud.com/jfs/u1/Jotta/Archive/RedGrab?mkDir=true" })
        val alloc = JSONObject(seen.first { it.url.endsWith("/files/v1/allocate") }.body)
        assertEquals("/jfs/Jotta/Archive/RedGrab/RedGrab backup 2026-12-22 links.zip", alloc.getString("path"))
        assertEquals(5L, alloc.getLong("bytes")); assertEquals("5d41402abc4b2a76b9719d911017c592", alloc.getString("md5"))
        assertTrue(Regex("""\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ""").matches(alloc.getString("modified")))
        // Every call to the file service carries the token; nothing else does.
        seen.forEach { s ->
            val toService = s.url.toHttpUrl().host.endsWith(".jottacloud.com")
            assertEquals(s.url, if (toService) "Bearer A1" else null, s.auth)
        }
    }

    @Test fun listingAndDownloadingAndASignInThatRanOut() {
        val store = Mem().apply { cloudRefresh = "R1"; cloudAccess = "A1"; cloudAccessExp = System.currentTimeMillis() / 1000 + 3600; cloudUser = "u1"; cloudTokenUrl = "https://cloud.elgiganten.se/t" }
        val seen = mutableListOf<Seen>()
        val http = client(seen) { req, _ ->
            when {
                req.url.queryParameter("mode") == "bin" -> 200 to "zipbytes"
                req.url.encodedPath == "/jfs/u1/Jotta/Archive/RedGrab" -> 200 to folderXml
                else -> 404 to ""
            }
        }
        val cloud = ElgigantenCloud(store, http)
        assertEquals(2, cloud.list().size)
        val out = ByteArrayOutputStream()
        cloud.download("RedGrab backup 2026-12-20 links.zip", out) {}
        assertEquals("zipbytes", out.toString())
        assertTrue(seen.last().url.startsWith("https://jfs.jottacloud.com/jfs/u1/Jotta/Archive/RedGrab/RedGrab%20backup%202026-12-20%20links.zip?mode=bin"))

        // No folder yet: no backups.
        assertEquals(emptyList<CloudFile>(), ElgigantenCloud(store, client(mutableListOf()) { _, _ -> 404 to "" }).list())
        // The lasting sign-in no longer works: you are asked to sign in again.
        store.cloudAccess = null
        val gone = ElgigantenCloud(store, client(mutableListOf()) { _, _ -> 400 to """{"error":"invalid_grant"}""" })
        try { gone.list(); fail("listed without a sign-in") } catch (e: CloudAuthException) { assertTrue(e.message!!.contains("again")) }
    }

    @Test fun eachFileGoesUpAsItselfAndComesBackFromItsOwnPlace() {
        assertTrue(ElgigantenCloud.isAppPath("files/abc.mp4"))
        assertTrue(ElgigantenCloud.isAppPath("files/imported/holiday.jpg"))
        assertTrue(ElgigantenCloud.isAppPath("RedGrab backup 2026-12-22 with files.zip"))
        listOf("files/../x.mp4", "files/a/b.mp4", "files/.hidden", "notes.txt", "files/", "../files/x.mp4").forEach { assertFalse(it, ElgigantenCloud.isAppPath(it)) }
        // The list names the backup's files; only places a backup may put back are taken from it.
        assertEquals(listOf(BackupFileLine("abc.mp4", 100, null), BackupFileLine("imported/holiday.jpg", -1, null)),
            Backup.fileLines("abc.mp4\t100\nimported/holiday.jpg\t-1\n../x\t1\nabc.mp4\t100\n\n"))
        // Every file in a folder listing, not only backups.
        assertEquals(setOf("RedGrab backup 2026-12-22 with files.zip", "RedGrab backup 2026-12-20 links.zip", "holiday.jpg"), ElgigantenCloud.readFolder(folderXml).map { it.name }.toSet())

        val store = Mem().apply { cloudRefresh = "R1"; cloudAccess = "A1"; cloudAccessExp = System.currentTimeMillis() / 1000 + 3600; cloudUser = "u1" }
        val seen = mutableListOf<Seen>()
        var uploaded = ""
        var range: String? = null
        val http = client(seen) { req, body ->
            when {
                req.url.queryParameter("mode") == "bin" -> 200 to "clip"
                req.url.encodedPath == "/jfs/u1/Jotta/Archive/RedGrab/files" -> 200 to folderXml
                req.url.encodedPath == "/files/v1/allocate" -> 200 to """{"state":"INCOMPLETE","upload_url":"https://up.jottacloud.com/u/1","resume_pos":2}"""
                req.url.host == "up.jottacloud.com" -> { uploaded = body; range = req.header("Range"); 201 to "{}" }
                req.url.queryParameter("mkDir") == "true" -> 200 to "<folder/>"
                else -> 404 to ""
            }
        }
        val cloud = ElgigantenCloud(store, http)
        assertEquals(96000L, cloud.files(ElgigantenCloud.FILES)["RedGrab backup 2026-12-22 with files.zip"]?.bytes)
        assertEquals(emptyMap<String, CloudFile>(), cloud.files("files/imported"))
        try { cloud.files("elsewhere"); fail("listed a folder the app doesn't use") } catch (_: IllegalArgumentException) {}
        // Read from where it is; an upload cut short goes on from where it stopped.
        cloud.upload("files/abc.mp4", 5, 0, "00", { "hello".byteInputStream() }) {}
        assertEquals("llo", uploaded)
        assertEquals("/jfs/Jotta/Archive/RedGrab/files/abc.mp4", JSONObject(seen.first { it.url.endsWith("/allocate") }.body).getString("path"))
        assertEquals("bytes=2-4", range)
        val out = ByteArrayOutputStream()
        cloud.download("files/imported/holiday.jpg", out) {}
        assertEquals("clip", out.toString())
        assertEquals("https://jfs.jottacloud.com/jfs/u1/Jotta/Archive/RedGrab/files/imported/holiday.jpg?mode=bin", seen.last().url)
        try { cloud.download("files/../secret", ByteArrayOutputStream()) {}; fail("fetched outside the app's places") } catch (_: IllegalArgumentException) {}
    }

    @Test fun aFileIsReadForThePlayerSignedInAndFromItsOwnPlaceOnly() {
        val store = Mem().apply { cloudAccess = "A"; cloudAccessExp = System.currentTimeMillis() / 1000 + 3600; cloudRefresh = "R"; cloudUser = "u1" }
        val cloud = ElgigantenCloud(store, client(mutableListOf()) { _, _ -> 200 to "" }, "Backups/Phone")
        val r = cloud.reading("files/abc.mp4")
        assertEquals("https://jfs.jottacloud.com/jfs/u1/Jotta/Archive/Backups/Phone/files/abc.mp4?mode=bin", r.url.toString())
        assertEquals("Bearer A", r.header("Authorization"))
        for (bad in listOf("files/../x.mp4", "other/abc.mp4", "files/abc.txt")) assertTrue(bad, runCatching { cloud.reading(bad) }.isFailure)
    }

    @Test fun theTrialPicksVideosOfEverySizeAndSaysHowTheyDid() {
        val files = (1..20).map { CloudFile("$it.mp4", it * 1000L, "") } + CloudFile("big.jpg", 99_000, "") + CloudFile("empty.mp4", 0, "")
        val picked = CloudTrial.pick(files.shuffled())
        assertEquals(CloudTrial.CLIPS, picked.size)
        assertEquals(1000L, picked.first().bytes); assertEquals(20_000L, picked.last().bytes)
        assertEquals(picked.sortedBy { it.bytes }, picked); assertEquals(picked.size, picked.toSet().size)
        assertEquals(2, CloudTrial.pick(files.take(2)).size)
        assertEquals(emptyList<CloudFile>(), CloudTrial.pick(emptyList()))
        val quick = CloudTrial.Line(5, 10.0, 640, 410); val near = CloudTrial.Line(5, 10.0, 500, 20, loaded = true); val slow = CloudTrial.Line(5, 10.0, 2000, 900, stops = 2)
        assertEquals("Starts in %.1f s · jumps in %.1f s · no stops".format(0.64, 0.41), CloudTrial.said(quick))
        assertTrue(CloudTrial.said(near).contains("jump already loaded")); assertTrue(CloudTrial.said(slow).endsWith("2 stops"))
        // A jump to what was there already says nothing about the cloud.
        assertEquals(640L to 900L, CloudTrial.middle(listOf(quick, near, slow, CloudTrial.Line(5, note = "Failed: HTTP 404"))))
    }

    @Test fun theFileGoesWhereverTheServiceSaysOverHttpsOnly() {
        val base = "https://api.jottacloud.com"
        assertEquals("https://upload.example.net/a?b=1", ElgigantenCloud.uploadAddress("https://upload.example.net/a?b=1").toString())
        assertEquals("$base/files/v1/upload/x", ElgigantenCloud.uploadAddress("/files/v1/upload/x").toString())
        listOf("", "  ", "http://up.jottacloud.com/x", "ftp://up.jottacloud.com/x").forEach { assertNull(it, ElgigantenCloud.uploadAddress(it)) }

        fun run(address: String): Pair<List<Seen>, Throwable?> {
            val store = Mem().apply { cloudRefresh = "R1"; cloudAccess = "A1"; cloudAccessExp = System.currentTimeMillis() / 1000 + 3600; cloudUser = "u1" }
            val seen = mutableListOf<Seen>()
            val http = client(seen) { req, _ ->
                if (req.url.encodedPath == "/files/v1/allocate") 200 to JSONObject().put("state", "INCOMPLETE").put("upload_url", address).put("resume_pos", 0).toString() else 200 to "<folder/>"
            }
            val e = runCatching { ElgigantenCloud(store, http).upload("files/abc.mp4", 5, 0, "00", { "hello".byteInputStream() }) {} }.exceptionOrNull()
            return seen to e
        }
        listOf("https://cloud.elgiganten.se/files/v1/upload/1", "https://upload.example.net/u/1").forEach { a ->
            val (ok, none) = run(a)
            assertNull(none)
            assertEquals(a, ok.last().url); assertEquals("hello", ok.last().body); assertEquals("Bearer A1", ok.last().auth)
        }
        // No address, or one without https: nothing is sent.
        listOf("", "http://upload.example.net/u/1").forEach { a ->
            val (seen, e) = run(a)
            assertTrue(e!!.message!!.contains("no upload address")); assertTrue(seen.last().url.endsWith("/files/v1/allocate"))
        }
    }

    @Test fun aBackupCutShortIsToldFromAWholeOne() {
        val out = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z -> z.putNextEntry(java.util.zip.ZipEntry("backup.json")); z.write(ByteArray(5000) { it.toByte() }); z.closeEntry() }
        val zip = out.toByteArray()
        assertTrue(Backup.closed(zip.takeLast(22).toByteArray()))
        assertFalse(Backup.closed(zip.take(zip.size / 2).takeLast(22).toByteArray()))
        assertFalse(Backup.closed(ByteArray(0)))
    }
}
