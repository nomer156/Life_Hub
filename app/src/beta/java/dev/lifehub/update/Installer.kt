package dev.lifehub.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import dev.lifehub.BuildConfig
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.security.MessageDigest

internal const val INSTALL_RESULT = BuildConfig.APPLICATION_ID + ".UPDATE_RESULT"

@Suppress("DEPRECATION")
private fun PackageInfo.signer(): String {
    val certificates = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
    val only = requireNotNull(certificates?.singleOrNull())
    return MessageDigest.getInstance("SHA-256").digest(only.toByteArray()).hex()
}

@Suppress("DEPRECATION")
internal fun Context.verifyPackage(apk: File, release: Release) {
    require(apk.isFile && apk.length() == release.size)
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val installed = packageManager.getPackageInfo(packageName, flags)
    val pkg = requireNotNull(packageManager.getPackageArchiveInfo(apk.absolutePath, flags))
    val code = if (Build.VERSION.SDK_INT >= 28) pkg.longVersionCode else pkg.versionCode.toLong()
    require(pkg.packageName == packageName && pkg.versionName == release.name)
    require(code == release.code && code > BuildConfig.VERSION_CODE)
    val app = requireNotNull(pkg.applicationInfo)
    require(app.minSdkVersion <= Build.VERSION.SDK_INT && app.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0)
    require(pkg.signer() == APP_CERT && installed.signer() == APP_CERT)
}

internal fun Context.installAllowed(): Boolean =
    runCatching { packageManager.canRequestPackageInstalls() }.getOrDefault(false)

/** Copy only to an OS session. Re-hash exactly the bytes to be installed, including cached downloads. */
internal suspend fun Context.stageUpdate(
    apk: File, release: Release, automatic: Boolean, created: (Int) -> Unit, beforeCommit: () -> Unit
) {
    verifyPackage(apk, release)
    val installer = packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(packageName)
        setSize(release.size)
        if (Build.VERSION.SDK_INT >= 31) {
            setRequireUserAction(if (automatic) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                else PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
    }
    val id = installer.createSession(params)
    try {
        created(id)
        installer.openSession(id).use { session ->
            val sha = MessageDigest.getInstance("SHA-256")
            var count = 0L
            session.openWrite("base.apk", 0, release.size).use { output ->
                apk.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n == -1) break
                        count += n
                        require(count <= release.size)
                        sha.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                }
                require(count == release.size && sha.digest().hex() == release.digest)
                session.fsync(output)
            }
            // PackageInstaller supplies the status extras, so the callback must be mutable and explicit.
            val result = Intent(this, UpdateResult::class.java).setAction(INSTALL_RESULT)
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val callback = PendingIntent.getBroadcast(this, id, result, PendingIntent.FLAG_CANCEL_CURRENT or mutable)
            currentCoroutineContext().ensureActive()
            check(installAllowed() && System.currentTimeMillis() / 1000 < release.expires)
            beforeCommit()
            session.commit(callback.intentSender)
        }
    } catch (failure: Exception) {
        runCatching { installer.abandonSession(id) }
        throw failure
    }
}

class UpdateResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != INSTALL_RESULT) return
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (id < 0) return
        (context.applicationContext as BetaApp).updates.result(id, intent)
    }
}
