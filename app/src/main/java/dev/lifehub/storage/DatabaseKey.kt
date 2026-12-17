package dev.lifehub.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A single-process vault. No key regeneration if any part of an existing DB is present. */
internal class DatabaseKey(context: Context, private val name: String) {
    val database = File(context.noBackupFilesDir, name)
    val envelope = File(context.noBackupFilesDir, "$name.key")
    val alias = "lifehub.$name.wrap.v1"

    fun load(): ByteArray {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        val existing = store.getKey(alias, null) as? SecretKey
        if (envelope.exists()) {
            return decrypt(checkNotNull(existing))
        }

        check(listOf("", "-wal", "-shm", "-journal").none { File(database.path + it).exists() })
        val wrappingKey = existing ?: generateWrappingKey()
        val password = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
        try {
            val cipher = Cipher.getInstance(ALGORITHM)
            cipher.init(Cipher.ENCRYPT_MODE, wrappingKey)
            cipher.updateAAD(alias.toByteArray())
            val nonce = cipher.iv
            check(nonce.size == IV_BYTES)
            val encrypted = nonce + cipher.doFinal(password)
            val atomic = AtomicFile(envelope)
            val stream = atomic.startWrite()
            try {
                stream.write(encrypted)
                atomic.finishWrite(stream)
            } catch (failure: Throwable) {
                atomic.failWrite(stream)
                throw failure
            }
            // Never create the DB before successfully reading back a persisted envelope.
            return decrypt(wrappingKey)
        } finally {
            password.fill(0)
        }
    }

    private fun decrypt(key: SecretKey): ByteArray {
        check(envelope.length() == (IV_BYTES + KEY_BYTES + TAG_BITS / 8).toLong())
        val bytes = AtomicFile(envelope).readFully()
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        cipher.updateAAD(alias.toByteArray())
        return cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
    }

    private fun generateWrappingKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(spec)
            generateKey()
        }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALGORITHM = "AES/GCM/NoPadding"
        const val KEY_BYTES = 32
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
