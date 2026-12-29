/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.news

import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.bcpg.SymmetricKeyAlgorithmTags
import org.bouncycastle.openpgp.PGPCompressedData
import org.bouncycastle.openpgp.PGPEncryptedDataGenerator
import org.bouncycastle.openpgp.PGPEncryptedDataList
import org.bouncycastle.openpgp.PGPLiteralData
import org.bouncycastle.openpgp.PGPLiteralDataGenerator
import org.bouncycastle.openpgp.PGPPBEEncryptedData
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.bc.BcPGPObjectFactory
import org.bouncycastle.openpgp.operator.bc.BcPBEDataDecryptorFactory
import org.bouncycastle.openpgp.operator.bc.BcPBEKeyEncryptionMethodGenerator
import org.bouncycastle.openpgp.operator.bc.BcPGPDataEncryptorBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPDigestCalculatorProvider
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.Date

/** Lo mismo que «gpg --symmetric --cipher-algo AES256 --s2k-digest-algo SHA512 --s2k-count 65011712». */
object Symmetric {
    /** 65011712 vueltas. */
    private const val COUNT = 0xff
    private const val BUFFER = 1 shl 16

    /** Lo que se escriba sale cifrado por [out], que queda abierto. Hay que cerrarlo para que termine bien. */
    fun encrypt(out: OutputStream, passphrase: String): OutputStream {
        val generator = PGPEncryptedDataGenerator(
            BcPGPDataEncryptorBuilder(SymmetricKeyAlgorithmTags.AES_256).setWithIntegrityPacket(true).setSecureRandom(SecureRandom()),
        )
        val sha512 = BcPGPDigestCalculatorProvider().get(HashAlgorithmTags.SHA512)
        generator.addMethod(BcPBEKeyEncryptionMethodGenerator(passphrase.toCharArray(), sha512, COUNT))
        val cipher = generator.open(out, ByteArray(BUFFER))
        val literal = PGPLiteralDataGenerator()
        val data = literal.open(cipher, PGPLiteralData.BINARY, "", Date(), ByteArray(BUFFER))
        return object : OutputStream() {
            override fun write(b: Int) = data.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = data.write(b, off, len)
            override fun close() {
                data.close()
                cipher.close()
                out.flush()
            }
        }
    }

    /** Lo descifrado, y al final la comprobación de que nadie lo cambió. */
    class Opened internal constructor(val data: InputStream, private val source: PGPPBEEncryptedData) {
        /** Después de leer todo [data]. */
        fun verified(): Boolean = source.verify()
    }

    /** Con otra contraseña falla acá, o al leer. */
    fun decrypt(input: InputStream, passphrase: String): Opened {
        val list = generateSequence(BcPGPObjectFactory(PGPUtil.getDecoderStream(input))) { it }.firstNotNullOf { f ->
            when (val o = f.nextObject() ?: throw IOException("Not OpenPGP")) {
                is PGPEncryptedDataList -> o
                else -> null
            }
        }
        val source = list.filterIsInstance<PGPPBEEncryptedData>().firstOrNull() ?: throw IOException("Not encrypted with a passphrase")
        if (!source.isIntegrityProtected) throw IOException("Not protected")
        val plain = source.getDataStream(BcPBEDataDecryptorFactory(passphrase.toCharArray(), BcPGPDigestCalculatorProvider()))
        var o = BcPGPObjectFactory(plain).nextObject()
        if (o is PGPCompressedData) o = BcPGPObjectFactory(o.dataStream).nextObject()
        return Opened((o as? PGPLiteralData ?: throw IOException("Not data")).inputStream, source)
    }
}
