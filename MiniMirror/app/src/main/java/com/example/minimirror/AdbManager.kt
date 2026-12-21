package com.example.minimirror

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

/**
 * Kết nối ADB tới máy được điều khiển.
 * Khoá RSA + chứng chỉ được lưu lại trong bộ nhớ app, nên chỉ cần ghép đôi (pair) một lần.
 */
class AdbManager private constructor(ctx: Context) : AbsAdbConnectionManager() {

    private val adbKey: PrivateKey
    private val adbCert: Certificate

    init {
        // API của adbd phía máy đích. Wireless debugging cần Android 11 (API 30) trở lên.
        setApi(Build.VERSION_CODES.R)

        val keyFile = File(ctx.filesDir, "adb_key.pk8")
        val certFile = File(ctx.filesDir, "adb_cert.der")
        if (keyFile.exists() && certFile.exists()) {
            adbKey = KeyFactory.getInstance("RSA")
                .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
            adbCert = CertificateFactory.getInstance("X.509")
                .generateCertificate(certFile.inputStream())
        } else {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048)
            val kp = kpg.generateKeyPair()
            val now = System.currentTimeMillis()
            val name = X500Name("CN=MiniMirror")
            val builder = JcaX509v3CertificateBuilder(
                name,
                BigInteger.valueOf(now),
                Date(now - 86_400_000L),
                Date(now + 3650L * 86_400_000L),
                name,
                kp.public,
            )
            val signer = JcaContentSignerBuilder("SHA256withRSA").build(kp.private)
            adbKey = kp.private
            adbCert = JcaX509CertificateConverter().getCertificate(builder.build(signer))
            keyFile.writeBytes(adbKey.encoded)
            certFile.writeBytes(adbCert.encoded)
        }
    }

    override fun getPrivateKey(): PrivateKey = adbKey
    override fun getCertificate(): Certificate = adbCert
    override fun getDeviceName(): String = "MiniMirror"

    companion object {
        @Volatile
        private var instance: AdbManager? = null

        fun get(ctx: Context): AdbManager =
            instance ?: synchronized(this) {
                instance ?: AdbManager(ctx.applicationContext).also { instance = it }
            }
    }
}
