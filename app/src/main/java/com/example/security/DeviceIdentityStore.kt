package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.vpn.OfflinePeerPass
import com.wireguard.crypto.Key
import com.wireguard.crypto.KeyPair
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.caithSecurityDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "caithvpn_secure_identity"
)

interface DeviceIdentityStore {
    suspend fun getOrCreateDeviceId(): String
    suspend fun getOrCreateKeyPair(): DeviceKeyMaterial
    suspend fun rotateKeyPair(): DeviceKeyMaterial
    suspend fun getPrivateKeyBase64(): String?
    suspend fun getPreferences(): LocalVpnPreferences
    suspend fun updatePreferences(transform: (LocalVpnPreferences) -> LocalVpnPreferences)
    suspend fun saveOfflinePass(pass: OfflinePeerPass)
    suspend fun getOfflinePass(): OfflinePeerPass?
    suspend fun clearOfflinePass()
    suspend fun clearAllLocalSecrets()
}

data class DeviceKeyMaterial(
    val deviceId: String,
    val publicKeyBase64: String,
    val privateKeyBase64: String,
)

data class LocalVpnPreferences(
    val hasCompletedOnboarding: Boolean = false,
    val blockIpv6Leaks: Boolean = true,
    val autoReconnectOnNetworkSwitch: Boolean = true,
    val customDnsOverride: String = "",
    val customPortOverride: Int? = null,
    val customMtu: Int = 1280,
    val provisioningBackendUrl: String = "",
    val preferredServerId: String = "",
    val excludedPackagesCsv: String = "",
)

/**
 * Stores the device's WireGuard Curve25519 private key encrypted with AES-256-GCM
 * backed by AndroidKeyStore. Private keys never leave the device.
 */
class KeystoreDeviceIdentityStore(
    private val context: Context,
) : DeviceIdentityStore {

    private val dataStore = context.applicationContext.caithSecurityDataStore

    override suspend fun getOrCreateDeviceId(): String = withContext(Dispatchers.IO) {
        val existing = dataStore.data.map { it[KEY_DEVICE_ID] }.first()
        if (!existing.isNullOrBlank()) return@withContext existing
        val generated = "dev_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        dataStore.edit { prefs -> prefs[KEY_DEVICE_ID] = generated }
        generated
    }

    override suspend fun getOrCreateKeyPair(): DeviceKeyMaterial = withContext(Dispatchers.IO) {
        val deviceId = getOrCreateDeviceId()
        val existingPriv = getPrivateKeyBase64()
        if (!existingPriv.isNullOrBlank()) {
            val restored = KeyPair(com.wireguard.crypto.Key.fromBase64(existingPriv))
            return@withContext DeviceKeyMaterial(
                deviceId = deviceId,
                publicKeyBase64 = restored.publicKey.toBase64(),
                privateKeyBase64 = restored.privateKey.toBase64(),
            )
        }
        rotateKeyPair()
    }

    override suspend fun rotateKeyPair(): DeviceKeyMaterial = withContext(Dispatchers.IO) {
        val deviceId = getOrCreateDeviceId()
        val keyPair = KeyPair()
        val privB64 = keyPair.privateKey.toBase64()
        val pubB64 = keyPair.publicKey.toBase64()
        val encrypted = encryptWithKeystore(privB64)
        dataStore.edit { prefs ->
            prefs[KEY_ENCRYPTED_PRIV] = encrypted
            prefs[KEY_PUBLIC_KEY] = pubB64
        }
        DeviceKeyMaterial(
            deviceId = deviceId,
            publicKeyBase64 = pubB64,
            privateKeyBase64 = privB64,
        )
    }

    override suspend fun getPrivateKeyBase64(): String? = withContext(Dispatchers.IO) {
        val encrypted = dataStore.data.map { it[KEY_ENCRYPTED_PRIV] }.first() ?: return@withContext null
        runCatching { decryptWithKeystore(encrypted) }.getOrNull()
    }

    override suspend fun getPreferences(): LocalVpnPreferences = withContext(Dispatchers.IO) {
        val prefs = dataStore.data.first()
        LocalVpnPreferences(
            hasCompletedOnboarding = prefs[KEY_ONBOARDED] ?: false,
            blockIpv6Leaks = prefs[KEY_BLOCK_IPV6] ?: true,
            autoReconnectOnNetworkSwitch = prefs[KEY_AUTO_RECONNECT] ?: true,
            customDnsOverride = prefs[KEY_CUSTOM_DNS] ?: "",
            customPortOverride = prefs[KEY_CUSTOM_PORT]?.toIntOrNull(),
            customMtu = prefs[KEY_CUSTOM_MTU]?.toIntOrNull() ?: 1280,
            provisioningBackendUrl = prefs[KEY_PROVISION_URL] ?: "",
            preferredServerId = prefs[KEY_PREFERRED_SERVER] ?: "",
            excludedPackagesCsv = prefs[KEY_EXCLUDED_PKGS] ?: "",
        )
    }

    override suspend fun updatePreferences(transform: (LocalVpnPreferences) -> LocalVpnPreferences) {
        withContext(Dispatchers.IO) {
            val current = getPreferences()
            val updated = transform(current)
            dataStore.edit { prefs ->
                prefs[KEY_ONBOARDED] = updated.hasCompletedOnboarding
                prefs[KEY_BLOCK_IPV6] = updated.blockIpv6Leaks
                prefs[KEY_AUTO_RECONNECT] = updated.autoReconnectOnNetworkSwitch
                prefs[KEY_CUSTOM_DNS] = updated.customDnsOverride
                if (updated.customPortOverride != null) {
                    prefs[KEY_CUSTOM_PORT] = updated.customPortOverride.toString()
                } else {
                    prefs.remove(KEY_CUSTOM_PORT)
                }
                prefs[KEY_CUSTOM_MTU] = updated.customMtu.toString()
                prefs[KEY_PROVISION_URL] = updated.provisioningBackendUrl
                prefs[KEY_PREFERRED_SERVER] = updated.preferredServerId
                prefs[KEY_EXCLUDED_PKGS] = updated.excludedPackagesCsv
            }
        }
    }

    override suspend fun saveOfflinePass(pass: OfflinePeerPass) {
        withContext(Dispatchers.IO) {
            val encryptedPriv = encryptWithKeystore(pass.clientPrivateKeyBase64)
            dataStore.edit { prefs ->
                prefs[KEY_OFFLINE_ID] = pass.deviceId
                prefs[KEY_OFFLINE_LABEL] = pass.label
                prefs[KEY_OFFLINE_IP] = pass.assignedIp
                prefs[KEY_OFFLINE_PRIV_GCM] = encryptedPriv
                prefs[KEY_OFFLINE_SRV_ID] = pass.serverId
                prefs[KEY_OFFLINE_SRV_NAME] = pass.serverName
                prefs[KEY_OFFLINE_HOST] = pass.endpointHost
                prefs[KEY_OFFLINE_PORT] = pass.listenPort.toString()
                prefs[KEY_OFFLINE_SRV_PUB] = pass.serverPublicKey
                prefs[KEY_OFFLINE_DNS] = pass.dnsServers
                prefs[KEY_OFFLINE_MTU] = pass.mtu.toString()
                prefs[KEY_OFFLINE_IPV6] = pass.blockIpv6Leaks
            }
        }
    }

    override suspend fun getOfflinePass(): OfflinePeerPass? = withContext(Dispatchers.IO) {
        val prefs = dataStore.data.first()
        val encPriv = prefs[KEY_OFFLINE_PRIV_GCM] ?: return@withContext null
        val ip = prefs[KEY_OFFLINE_IP] ?: return@withContext null
        val host = prefs[KEY_OFFLINE_HOST] ?: return@withContext null
        val srvPub = prefs[KEY_OFFLINE_SRV_PUB] ?: return@withContext null
        val priv = runCatching { decryptWithKeystore(encPriv) }.getOrNull() ?: return@withContext null
        val kp = runCatching { KeyPair(Key.fromBase64(priv)) }.getOrNull() ?: return@withContext null
        OfflinePeerPass(
            deviceId = prefs[KEY_OFFLINE_ID] ?: "offline_peer",
            label = prefs[KEY_OFFLINE_LABEL] ?: "Community Member",
            assignedIp = ip,
            clientPrivateKeyBase64 = kp.privateKey.toBase64(),
            clientPublicKeyBase64 = kp.publicKey.toBase64(),
            serverId = prefs[KEY_OFFLINE_SRV_ID] ?: "home_primary",
            serverName = prefs[KEY_OFFLINE_SRV_NAME] ?: "CAITHVPN Gateway",
            endpointHost = host,
            listenPort = prefs[KEY_OFFLINE_PORT]?.toIntOrNull() ?: 51820,
            serverPublicKey = srvPub,
            dnsServers = prefs[KEY_OFFLINE_DNS] ?: "1.1.1.1, 9.9.9.9",
            mtu = prefs[KEY_OFFLINE_MTU]?.toIntOrNull() ?: 1280,
            blockIpv6Leaks = prefs[KEY_OFFLINE_IPV6] ?: true,
        )
    }

    override suspend fun clearOfflinePass() {
        withContext(Dispatchers.IO) {
            dataStore.edit { prefs ->
                prefs.remove(KEY_OFFLINE_ID)
                prefs.remove(KEY_OFFLINE_LABEL)
                prefs.remove(KEY_OFFLINE_IP)
                prefs.remove(KEY_OFFLINE_PRIV_GCM)
                prefs.remove(KEY_OFFLINE_SRV_ID)
                prefs.remove(KEY_OFFLINE_SRV_NAME)
                prefs.remove(KEY_OFFLINE_HOST)
                prefs.remove(KEY_OFFLINE_PORT)
                prefs.remove(KEY_OFFLINE_SRV_PUB)
                prefs.remove(KEY_OFFLINE_DNS)
                prefs.remove(KEY_OFFLINE_MTU)
                prefs.remove(KEY_OFFLINE_IPV6)
            }
        }
    }

    override suspend fun clearAllLocalSecrets() {
        withContext(Dispatchers.IO) {
            dataStore.edit { prefs ->
                prefs.remove(KEY_ENCRYPTED_PRIV)
                prefs.remove(KEY_PUBLIC_KEY)
            }
        }
    }

    private fun getOrCreateAesKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encryptWithKeystore(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(1 + iv.size + cipherBytes.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decryptWithKeystore(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        require(combined.size > 2) { "Invalid encrypted key blob" }
        val ivLen = combined[0].toInt() and 0xFF
        require(combined.size > 1 + ivLen) { "Corrupted key IV" }
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(128, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, StandardCharsets.UTF_8)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEYSTORE_ALIAS = "caithvpn_wg_identity_aes256"
        const val TRANSFORMATION = "AES/GCM/NoPadding"

        val KEY_DEVICE_ID = stringPreferencesKey("device_id")
        val KEY_ENCRYPTED_PRIV = stringPreferencesKey("wg_private_key_gcm")
        val KEY_PUBLIC_KEY = stringPreferencesKey("wg_public_key")
        val KEY_ONBOARDED = booleanPreferencesKey("onboarded")
        val KEY_BLOCK_IPV6 = booleanPreferencesKey("block_ipv6")
        val KEY_AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val KEY_CUSTOM_DNS = stringPreferencesKey("custom_dns")
        val KEY_CUSTOM_PORT = stringPreferencesKey("custom_port")
        val KEY_CUSTOM_MTU = stringPreferencesKey("custom_mtu")
        val KEY_PROVISION_URL = stringPreferencesKey("provision_url")
        val KEY_PREFERRED_SERVER = stringPreferencesKey("preferred_server")
        val KEY_EXCLUDED_PKGS = stringPreferencesKey("excluded_pkgs")

        val KEY_OFFLINE_ID = stringPreferencesKey("offline_id")
        val KEY_OFFLINE_LABEL = stringPreferencesKey("offline_label")
        val KEY_OFFLINE_IP = stringPreferencesKey("offline_ip")
        val KEY_OFFLINE_PRIV_GCM = stringPreferencesKey("offline_priv_gcm")
        val KEY_OFFLINE_SRV_ID = stringPreferencesKey("offline_srv_id")
        val KEY_OFFLINE_SRV_NAME = stringPreferencesKey("offline_srv_name")
        val KEY_OFFLINE_HOST = stringPreferencesKey("offline_host")
        val KEY_OFFLINE_PORT = stringPreferencesKey("offline_port")
        val KEY_OFFLINE_SRV_PUB = stringPreferencesKey("offline_srv_pub")
        val KEY_OFFLINE_DNS = stringPreferencesKey("offline_dns")
        val KEY_OFFLINE_MTU = stringPreferencesKey("offline_mtu")
        val KEY_OFFLINE_IPV6 = booleanPreferencesKey("offline_ipv6")
    }
}
