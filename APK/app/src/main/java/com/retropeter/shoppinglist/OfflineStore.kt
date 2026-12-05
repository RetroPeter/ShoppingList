package com.retropeter.shoppinglist

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Last list state received from the server (what the list shows offline); a local list itself. */
@Serializable
data class OfflineSnapshot(
    val name: String,
    val items: List<Item>,
    val photos: List<LibraryPhoto> = emptyList(),
    val revision: Long = 0L,
)

/** Everything kept on the phone for one list. */
@Serializable
data class OfflineList(
    val snapshot: OfflineSnapshot? = null,
    val ops: List<PendingOp> = emptyList(),
    /** Next temporary id for an item added offline (counts down). */
    val nextClientId: Long = -1L,
)

/** Local, encrypted copy of lists, their photos and pending changes. */
interface OfflineStore {
    fun load(identity: ListIdentity): OfflineList?
    fun save(identity: ListIdentity, data: OfflineList)

    /** The list and its photos. */
    fun delete(identity: ListIdentity)

    /** JPEG of photo [name] ([thumb] = the thumbnail); null = not on this phone. */
    fun photo(identity: ListIdentity, name: String, thumb: Boolean): ByteArray?
    fun savePhoto(identity: ListIdentity, name: String, thumb: Boolean, jpeg: ByteArray)

    /** Deletes every photo of the list except [names]. */
    fun keepPhotos(identity: ListIdentity, names: Set<String>)

    /** The photo got its server name after the upload. */
    fun renamePhoto(identity: ListIdentity, from: String, to: String)

    /** Everything of [from] now belongs to [to] (a local list moved to a server). */
    fun move(from: ListIdentity, to: ListIdentity)

    /** Nothing is kept (tests, or when the storage is unavailable). */
    object None : OfflineStore {
        override fun load(identity: ListIdentity): OfflineList? = null
        override fun save(identity: ListIdentity, data: OfflineList) = Unit
        override fun delete(identity: ListIdentity) = Unit
        override fun photo(identity: ListIdentity, name: String, thumb: Boolean): ByteArray? = null
        override fun savePhoto(identity: ListIdentity, name: String, thumb: Boolean, jpeg: ByteArray) = Unit
        override fun keepPhotos(identity: ListIdentity, names: Set<String>) = Unit
        override fun renamePhoto(identity: ListIdentity, from: String, to: String) = Unit
        override fun move(from: ListIdentity, to: ListIdentity) = Unit
    }
}

interface Crypter {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(data: ByteArray): ByteArray
}

/**
 * AES-256-GCM with a key that lives in the Android Keystore (it never leaves
 * the secure hardware where the device has one). Layout: version, 12-byte IV, ciphertext.
 */
class KeystoreCrypter(private val alias: String = "shoppinglist_offline_v1") : Crypter {
    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return byteArrayOf(VERSION) + cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(data: ByteArray): ByteArray {
        require(data.size > 1 + IV_SIZE && data[0] == VERSION) { "unknown format" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 1, IV_SIZE))
        return cipher.doFinal(data, 1 + IV_SIZE, data.size - 1 - IV_SIZE)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val VERSION: Byte = 1
    }
}

/**
 * One encrypted file per list in [dir], its photos in a folder next to it.
 * File and folder names are hashes of server and list code (photos: of the
 * photo name), so they reveal neither. A file that cannot be decrypted (key
 * lost after a restore, damaged) is deleted: the list is then loaded from
 * the server, a photo downloaded again.
 */
class FileOfflineStore(private val dir: File, private val crypter: Crypter) : OfflineStore {
    private val json = Json { ignoreUnknownKeys = true }

    private fun key(identity: ListIdentity): String = hash("${identity.apiUrl}|${identity.code}")

    private fun file(identity: ListIdentity): File = File(dir, key(identity) + ".bin")

    private fun photoDir(identity: ListIdentity): File = File(dir, key(identity))

    private fun photoFile(identity: ListIdentity, name: String, thumb: Boolean): File =
        File(photoDir(identity), hash(name) + if (thumb) ".thumb" else ".full")

    override fun load(identity: ListIdentity): OfflineList? {
        val file = file(identity)
        val plain = read(file) ?: return null
        return try {
            json.decodeFromString<OfflineList>(plain.decodeToString())
        } catch (e: Exception) {
            file.delete()
            null
        }
    }

    override fun save(identity: ListIdentity, data: OfflineList) =
        write(file(identity), json.encodeToString(data).toByteArray())

    override fun delete(identity: ListIdentity) {
        file(identity).delete()
        photoDir(identity).deleteRecursively()
    }

    override fun photo(identity: ListIdentity, name: String, thumb: Boolean): ByteArray? =
        read(photoFile(identity, name, thumb))

    override fun savePhoto(identity: ListIdentity, name: String, thumb: Boolean, jpeg: ByteArray) =
        write(photoFile(identity, name, thumb), jpeg)

    override fun keepPhotos(identity: ListIdentity, names: Set<String>) {
        val kept = names.flatMap { name -> listOf(true, false).map { photoFile(identity, name, it).name } }.toSet()
        photoDir(identity).listFiles()?.filterNot { it.name in kept }?.forEach { it.delete() }
    }

    override fun renamePhoto(identity: ListIdentity, from: String, to: String) {
        for (thumb in listOf(true, false)) photoFile(identity, from, thumb).renameTo(photoFile(identity, to, thumb))
    }

    override fun move(from: ListIdentity, to: ListIdentity) {
        delete(to)
        file(from).renameTo(file(to))
        photoDir(from).renameTo(photoDir(to))
    }

    /** Decrypted content; null when missing or unreadable (then the file goes). */
    private fun read(file: File): ByteArray? {
        if (!file.exists()) return null
        return try {
            crypter.decrypt(file.readBytes())
        } catch (e: Exception) {
            file.delete()
            null
        }
    }

    /** Encrypted, via a temporary file so a crash never leaves half a file. */
    private fun write(file: File, plain: ByteArray) {
        try {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeBytes(crypter.encrypt(plain))
            if (!temp.renameTo(file)) {
                file.delete()
                if (!temp.renameTo(file)) temp.delete()
            }
        } catch (e: Exception) {
            // Without storage the app still works online; only the offline copy is missing.
        }
    }

    private fun hash(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        /** In the app's no-backup folder: the copy never reaches a cloud backup. */
        fun create(context: Context): OfflineStore =
            FileOfflineStore(File(context.noBackupFilesDir, "offline"), KeystoreCrypter())
    }
}
