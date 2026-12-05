package com.example.data

import com.google.firebase.auth.FirebaseAuth
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class BackendProvisionResponse(
    val assignedIp: String,
    val peerStatus: String,
    val endpointHost: String,
    val listenPort: Int,
    val serverPublicKey: String,
    val message: String,
)

class ProvisioningApiClient(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun requestPeerProvisioning(
        baseUrl: String,
        deviceId: String,
        deviceName: String,
        publicKey: String,
        serverId: String,
    ): Result<BackendProvisionResponse> = withContext(Dispatchers.IO) {
        try {
            val cleanBase = baseUrl.trim().trimEnd('/')
            require(cleanBase.startsWith("https://") || cleanBase.startsWith("http://127.0.0.1") || cleanBase.startsWith("http://10.0.2.2")) {
                "Provisioning backend URL must use HTTPS (or local dev loopback)."
            }
            val user = auth.currentUser
                ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
            val idToken = user.getIdToken(false).await().token
                ?: return@withContext Result.failure(IllegalStateException("Unable to obtain Firebase ID token"))

            val jsonBody = JSONObject().apply {
                put("deviceId", deviceId)
                put("deviceName", deviceName)
                put("publicKey", publicKey)
                put("serverId", serverId)
            }.toString()

            val request = Request.Builder()
                .url("$cleanBase/api/provisionPeer")
                .addHeader("Authorization", "Bearer $idToken")
                .addHeader("Content-Type", "application/json")
                .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(request).execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errMsg = runCatching {
                        JSONObject(bodyText).optString("error").ifBlank { bodyText }
                    }.getOrDefault("HTTP ${response.code}")
                    return@withContext Result.failure(IllegalStateException("Provisioning backend error (${response.code}): $errMsg"))
                }
                val json = JSONObject(bodyText)
                Result.success(
                    BackendProvisionResponse(
                        assignedIp = json.getString("assignedIp"),
                        peerStatus = json.optString("peerStatus", "ACTIVE"),
                        endpointHost = json.optString("endpointHost", ""),
                        listenPort = json.optInt("listenPort", 51820),
                        serverPublicKey = json.optString("serverPublicKey", ""),
                        message = json.optString("message", "Peer provisioned"),
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun checkServerHealth(baseUrl: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val cleanBase = baseUrl.trim().trimEnd('/')
            require(cleanBase.startsWith("https://") || cleanBase.startsWith("http://127.0.0.1") || cleanBase.startsWith("http://10.0.2.2")) {
                "Health endpoint URL must use HTTPS."
            }
            val user = auth.currentUser
                ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
            val idToken = user.getIdToken(false).await().token
                ?: return@withContext Result.failure(IllegalStateException("Missing Firebase ID token"))

            val request = Request.Builder()
                .url("$cleanBase/api/serverHealth")
                .addHeader("Authorization", "Bearer $idToken")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${response.code}: $body"))
                }
                Result.success(body)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
