package com.lumni.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * .conf dogrulama ve Endpoint ayristirma testleri.
 * Bu fonksiyonlar guvenlik acisindan kritiktir; regresyon testi zorunludur.
 */
class ConfigValidationTest {

    private val validKey = "wL4Bp3QyR/NjJ2FzaQUMC84k/dwphi+CjyVlc9hcMVk="
    private val otherKey = "aB1Cd2EfG/HiJkLmNoPqRsTuVwXyZ0123456789abcD="

    private fun conf(
        privateKey: String = validKey,
        address: String = "10.66.0.2/32",
        publicKey: String = otherKey,
        endpoint: String = "vpn.ornek.com:51810",
        extra: String = ""
    ) = """
        [Interface]
        PrivateKey = $privateKey
        Address = $address
        $extra

        [Peer]
        PublicKey = $publicKey
        Endpoint = $endpoint
        AllowedIPs = 0.0.0.0/0
    """.trimIndent()

    // --- splitEndpoint ---

    @Test
    fun `ipv4 endpoint ayristirilir`() {
        assertEquals("vpn.ornek.com" to 51810, split("vpn.ornek.com:51810"))
    }

    @Test
    fun `ipv6 endpoint kapsayici ile ayristirilir`() {
        assertEquals("2001:db8::1" to 51820, split("[2001:db8::1]:51820"))
    }

    @Test
    fun `portsuz endpoint varsayilan portu kullanir`() {
        assertEquals("vpn.ornek.com" to 51810, split("vpn.ornek.com"))
    }

    @Test
    fun `kapsayicisiz ipv6 reddedilir`() {
        assertNull(split("2001:db8::1:51820"))
    }

    @Test
    fun `gecersiz port reddedilir`() {
        assertNull(split("vpn.ornek.com:abc"))
    }

    private fun split(v: String) = EndpointParser.split(v)

    // --- validateConfig ---

    @Test
    fun `gecerli conf kabul edilir`() {
        assertNull(ConfigValidator.validate(conf()))
    }

    @Test
    fun `bos conf reddedilir`() {
        assertNotNull(ConfigValidator.validate(""))
    }

    @Test
    fun `eksik PrivateKey reddedilir`() {
        assertNotNull(ConfigValidator.validate(conf(privateKey = "kisa")))
    }

    @Test
    fun `ayni private ve public key reddedilir`() {
        assertNotNull(ConfigValidator.validate(conf(publicKey = validKey)))
    }

    @Test
    fun `localhost endpoint reddedilir`() {
        assertNotNull(ConfigValidator.validate(conf(endpoint = "localhost:51810")))
    }

    @Test
    fun `ozel ag endpoint reddedilir`() {
        assertNotNull(ConfigValidator.validate(conf(endpoint = "192.168.1.5:51810")))
        assertNotNull(ConfigValidator.validate(conf(endpoint = "10.0.0.1:51810")))
        assertNotNull(ConfigValidator.validate(conf(endpoint = "172.16.4.4:51810")))
    }

    @Test
    fun `PostUp komutu reddedilir`() {
        assertNotNull(ConfigValidator.validate(conf(extra = "PostUp = rm -rf /")))
    }

    @Test
    fun `gecersiz MTU reddedilir`() {
        assertNotNull(ConfigValidator.validate(conf(extra = "MTU = 99999")))
    }

    @Test
    fun `gecersiz Address reddedilir`() {
        assertNotNull(ConfigValidator.validate(conf(address = "sadece-metin")))
    }

    @Test
    fun `NUL karakteri reddedilir`() {
        assertNotNull(ConfigValidator.validate(conf() + "\u0000"))
    }
}
