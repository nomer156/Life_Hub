package dev.lifehub.update

import android.os.Build
import android.net.Network
import dev.lifehub.BuildConfig
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

internal const val APP_CERT = "840048194979c123ff3f7c61d8628c3619c46036d6b66a5e29985af0a4411eaf"
private const val PUBLIC_KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEqpX9dAN5zVhgTXajfMdXLg4s/Ia5mbad6R6tRI99Z3hAYr80D+YlAJw+W7E0RCcRmWhyzI455yV1LdVwv9RFiQ=="
private const val ROOT = "https://raw.githubusercontent.com/nomer156/Life_Hub/"
private const val FEED = ROOT + "refs/heads/main/updates/beta.v1"
private const val LIMIT = 8192
private const val MAX_BYTES = 128L * 1024 * 1024
internal class Incompatible : Exception()
internal class Expired : Exception()

internal data class Release(
    val code: Long, val name: String, val size: Long, val digest: String,
    val commit: String, val notes: String, val expires: Long
) {
    val url get() = ROOT + commit + "/LifeHub.apk"
}

internal fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

/** The first ASCII line is a DER signature in Base64. Verify the remaining bytes before parsing. */
internal fun signedRelease(bytes: ByteArray, floor: Long, now: Long = System.currentTimeMillis() / 1000): Release {
    require(bytes.size in 1..LIMIT)
    val separator = bytes.indexOf(10.toByte())
    require(separator in 80..128)
    val base64 = Base64.getDecoder()
    val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(base64.decode(PUBLIC_KEY)))
    val body = bytes.copyOfRange(separator + 1, bytes.size)
    val verifier = Signature.getInstance("SHA256withECDSA")
    verifier.initVerify(key)
    verifier.update(body)
    require(verifier.verify(base64.decode(bytes.copyOfRange(0, separator))))
    val lines = body.toString(Charsets.US_ASCII).split('\n')
    require(lines.size == 15 && lines.last().isEmpty())
    require(lines[0] == "lifehub-update-v1-p256" && lines[1] == "beta" && lines[2] == BuildConfig.APPLICATION_ID)
    val code = lines[3].toLong()
    require(code in 1..2_100_000_000L && code >= floor)
    val name = lines[4]
    require(name.matches(Regex("""[0-9]+\.[0-9]+\.[0-9]+-beta\.[0-9]+""")))
    val minSdk = lines[5].toInt()
    val abis = lines[6].split(',')
    if (minSdk !in 26..Build.VERSION.SDK_INT || Build.SUPPORTED_ABIS.none { it in abis }) throw Incompatible()
    val commit = lines[7]
    val size = lines[8].toLong()
    val hash = lines[9]
    require(commit.matches(Regex("[a-f0-9]{40}")) && size in 1..MAX_BYTES)
    require(hash.matches(Regex("[a-f0-9]{64}")) && lines[10] == APP_CERT)
    val issued = lines[11].toLong()
    val expires = lines[12].toLong()
    require(issued in 1_700_000_000L..8_000_000_000L)
    require(expires in (issued + 1)..(issued + 180L * 86400))
    if (now < issued - 3600 || now >= expires) throw Expired()
    val notes = base64.decode(lines[13]).toString(Charsets.UTF_8)
    require(notes.length <= 420 && notes.none { it.isISOControl() })
    return Release(code, name, size, hash, commit, notes, expires)
}

// Only these two URL shapes are reachable. No records, version, device ID or analytics parameters.
private suspend fun <T> readHttps(network: Network?, url: String, limit: Long, read: suspend (InputStream) -> T): T {
    val endpoint = URL(url)
    val http = (network?.openConnection(endpoint) ?: endpoint.openConnection()) as HttpsURLConnection
    try {
        http.instanceFollowRedirects = false
        http.connectTimeout = 12_000
        http.readTimeout = 20_000
        http.useCaches = false
        http.setRequestProperty("Accept-Encoding", "identity")
        http.setRequestProperty("User-Agent", "LifeHub-Updates")
        http.setRequestProperty("Cache-Control", "no-cache")
        if (http.responseCode != 200) throw IOException("feed")
        require(http.contentLengthLong <= limit)
        return http.inputStream.use { read(it) }
    } finally { http.disconnect() }
}

internal suspend fun fetchFeed(network: Network?): ByteArray = readHttps(network, FEED, LIMIT.toLong()) { input ->
    val buffer = ByteArray(LIMIT + 1)
    var total = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val n = input.read(buffer, total, buffer.size - total)
        if (n < 0) break
        total += n
        require(total <= LIMIT)
    }
    buffer.copyOf(total)
}

internal suspend fun download(network: Network?, release: Release, target: File, progress: (Int) -> Unit) {
    require(target.parentFile!!.usableSpace >= release.size * 2 + 8L * 1024 * 1024) { "space" }
    readHttps(network, release.url, release.size) { input ->
        val sha = MessageDigest.getInstance("SHA-256")
        var count = 0L
        var shown = -1
        val buffer = ByteArray(64 * 1024)
        FileOutputStream(target).use { output ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n == -1) break
                count += n
                require(count <= release.size)
                output.write(buffer, 0, n)
                sha.update(buffer, 0, n)
                val percent = (count * 100 / release.size).toInt()
                if (shown != percent) { progress(percent); shown = percent }
            }
            output.fd.sync()
        }
        require(count == release.size && sha.digest().hex() == release.digest)
    }
}
