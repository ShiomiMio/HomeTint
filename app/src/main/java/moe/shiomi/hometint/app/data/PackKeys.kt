// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.WorkerThread
import androidx.compose.runtime.mutableIntStateOf
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Calendar
import java.util.Date
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import moe.shiomi.hometint.apk.Certificates
import moe.shiomi.hometint.format.Safe

/**
 * The keys packs are signed with. Two kinds:
 * - this phone's key (IconPackExport.Keys, in the Android Keystore: it never leaves the phone), so a pack signed with
 *   it is only ever updated from here;
 * - the author's key: made here or imported from a .p12 file, and exported to one (with a password) to go on updating
 *   the packs one has shared from another phone. It is kept encrypted with a key of the Android Keystore.
 * Each pack remembers the certificate it was signed with (Record.signer) and is only made again with that key: a
 * pack never changes signer, which would make it a different app to everyone who has it.
 */
object PackKeys {
    const val PASSWORD_MIN = 8
    private const val P12_MAX = 1 shl 20
    private const val WRAP_ALIAS = "hometint_pack_author_wrap"
    private val FINGERPRINT = Regex("[0-9a-f]{64}")

    class Author internal constructor(val key: PrivateKey, val cert: X509Certificate) {
        val fingerprint: String = fingerprint(cert)
    }

    /** Bumped when the author's key changes (Compose reads it). */
    val tick = mutableIntStateOf(0)

    @Volatile
    private var cached: Author? = null

    private fun file(ctx: Context) = File(ctx.filesDir, "pack_author_key.bin")

    fun fingerprint(cert: X509Certificate): String = MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }

    /** A fingerprint as people compare them: its first 8 bytes, "AB:CD:…". */
    fun short(fingerprint: String): String = fingerprint.take(16).chunked(2).joinToString(":").uppercase()

    fun isFingerprint(s: String?) = s != null && FINGERPRINT.matches(s)

    /** The author's key, if there is one that can be read. */
    @WorkerThread
    fun author(ctx: Context): Author? = runCatching { read(ctx) }.getOrNull()

    /** The author's key, or null when there is none; throws when it is there but can't be read (it may be the next time). */
    private fun read(ctx: Context): Author? = cached ?: try {
        load(ctx)?.also { cached = it }
    } catch (e: Exception) {
        throw IllegalStateException(ctx.getString(moe.shiomi.hometint.R.string.pack_key_unreadable), e)
    }

    /** Whether an author's key is stored here, readable or not. */
    @WorkerThread
    fun kept(ctx: Context): Boolean = file(ctx).isFile

    /** Makes a new key (EC P-256, certificate valid 30 years, as stores ask for at least 25) under [name]; replaces any. */
    @WorkerThread
    fun generate(ctx: Context, name: String): Author {
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val until = Calendar.getInstance().apply { add(Calendar.YEAR, 30) }.time
        val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)
        val cn = Safe.text(name, 64).ifEmpty { "HomeTint icon pack author" }
        return save(ctx, Author(keys.private, Certificates.selfSigned(keys, cn, Date(), until, serial)))
    }

    /**
     * Reads a .p12 file with [password]: its first key with a certificate that is strong enough (EC of 256 bits or more,
     * RSA of 2048 or more), still valid and really the key's; it replaces any. Null when there is none such.
     */
    @WorkerThread
    fun import(ctx: Context, input: InputStream, password: CharArray): Author? {
        val bytes = upTo(input, P12_MAX + 1)
        if (bytes.size > P12_MAX) return null
        val ks = runCatching { KeyStore.getInstance("PKCS12").apply { load(bytes.inputStream(), password) } }.getOrNull() ?: return null
        for (alias in ks.aliases().toList()) {
            if (!ks.isKeyEntry(alias)) continue
            val key = runCatching { ks.getKey(alias, password) as? PrivateKey }.getOrNull() ?: continue
            val cert = ks.getCertificate(alias) as? X509Certificate ?: continue
            if (!usable(key, cert)) continue
            return save(ctx, Author(key, cert))
        }
        return null
    }

    /** Strong enough, still valid, and the certificate's public key is the key's. */
    internal fun usable(key: PrivateKey, cert: X509Certificate): Boolean {
        val strong = when (val pub = cert.publicKey) {
            is ECPublicKey -> key.algorithm == "EC" && pub.params.curve.field.fieldSize >= 256
            is RSAPublicKey -> key.algorithm == "RSA" && pub.modulus.bitLength() >= 2048
            else -> false
        }
        if (!strong || runCatching { cert.checkValidity() }.isFailure) return false
        val jca = if (key.algorithm == "EC") "SHA256withECDSA" else "SHA256withRSA"
        val probe = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return runCatching {
            val sig = Signature.getInstance(jca).run { initSign(key); update(probe); sign() }
            Signature.getInstance(jca).run { initVerify(cert.publicKey); update(probe); verify(sig) }
        }.getOrDefault(false)
    }

    /** Writes the author's key to [out] as a .p12 file locked with [password]. */
    @WorkerThread
    fun export(ctx: Context, out: OutputStream, password: CharArray) {
        val a = author(ctx) ?: error("no author key")
        KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("hometint", a.key, password, arrayOf(a.cert))
        }.store(out, password)
    }

    /** Removes the author's key; returns what [restore] takes back (for Undo). */
    @WorkerThread
    fun remove(ctx: Context): ByteArray? {
        val f = file(ctx)
        val before = f.takeIf { it.isFile }?.readBytes()
        f.delete()
        cached = null
        tick.intValue++
        return before
    }

    /** Puts back what [remove] or a replacement took ([blob] as stored; null: there was no key). */
    @WorkerThread
    fun restore(ctx: Context, blob: ByteArray?) {
        if (blob == null) file(ctx).delete() else Durable.write(file(ctx), blob)
        cached = null
        tick.intValue++
    }

    /** What is stored now (for Undo before a replacement). */
    @WorkerThread
    fun stored(ctx: Context): ByteArray? = file(ctx).takeIf { it.isFile }?.readBytes()

    /**
     * The key to sign pack [r] with: the one it was signed with (by fingerprint; a pack from before has this phone's),
     * or null when that key isn't here (made on another phone, or the author's key was removed or replaced).
     */
    @WorkerThread
    fun signerFor(ctx: Context, r: IconPackExport.Record): Pair<PrivateKey, X509Certificate>? {
        val device = IconPackExport.Keys.get()
        val wanted = r.signer ?: return device
        if (wanted == fingerprint(device.second)) return device
        val a = read(ctx) ?: return null
        return if (a.fingerprint == wanted) a.key to a.cert else null
    }

    /**
     * The signer a new pack gets: the author's key when there is one, else this phone's. Throws when the author's can't be
     * read: a pack never changes signer, so it must not quietly get the phone's.
     */
    @WorkerThread
    fun forNewPack(ctx: Context): String = read(ctx)?.fingerprint ?: fingerprint(IconPackExport.Keys.get().second)

    // ---- storage: algorithm, PKCS #8 key and certificate, encrypted with AES-GCM under a key of the Android Keystore ----

    private fun save(ctx: Context, a: Author): Author {
        val plain = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use { d ->
                d.writeUTF(a.key.algorithm)
                a.key.encoded.let { d.writeInt(it.size); d.write(it) }
                a.cert.encoded.let { d.writeInt(it.size); d.write(it) }
            }
        }.toByteArray()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, wrapKey())
        // (One that can't be read now is kept beside it: it may be readable again.)
        if (kept(ctx) && author(ctx) == null) Durable.setAside(file(ctx))
        Durable.write(file(ctx), c.iv + c.doFinal(plain))
        plain.fill(0)
        cached = a
        tick.intValue++
        return a
    }

    private fun load(ctx: Context): Author? {
        val blob = file(ctx).takeIf { it.isFile }?.readBytes() ?: return null
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, blob, 0, 12))
        val plain = c.doFinal(blob, 12, blob.size - 12)
        DataInputStream(plain.inputStream()).use { d ->
            val alg = d.readUTF()
            val key = ByteArray(d.readInt()).also(d::readFully)
            val cert = ByteArray(d.readInt()).also(d::readFully)
            val pk = KeyFactory.getInstance(alg).generatePrivate(PKCS8EncodedKeySpec(key))
            key.fill(0)
            val x = CertificateFactory.getInstance("X.509").generateCertificate(cert.inputStream()) as X509Certificate
            return Author(pk, x)
        }
    }

    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build(),
            )
        }.generateKey()
    }

    private fun upTo(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
