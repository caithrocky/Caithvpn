package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class CaithVpnRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    suspend fun checkIsAdmin(userId: String): Boolean {
        val current = auth.currentUser
        val email = current?.email?.trim()?.lowercase()
        if (current != null && current.uid == userId && current.isEmailVerified &&
            email != null && email in BOOTSTRAPPED_ADMIN_EMAILS
        ) {
            return true
        }
        return try {
            val snap = db.collection("admins").document(userId).get().await()
            snap.exists()
        } catch (_: Exception) {
            false
        }
    }

    fun observeUserAccount(userId: String): Flow<UserAccount?> {
        val path = "users/$userId"
        return db.collection("users").document(userId)
            .snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) null
                else snapshot.toObject(UserAccount::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                logFlowError(error, OperationType.GET, path, userId)
                throw error
            }
    }

    fun observeUserDevices(userId: String): Flow<List<DevicePeer>> {
        val path = "users/$userId/devices"
        return db.collection("users").document(userId).collection("devices")
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(DevicePeer::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedByDescending { it.updatedAt ?: it.createdAt }
            }
            .catch { error ->
                logFlowError(error, OperationType.LIST, path, userId)
                throw error
            }
    }

    fun observeApprovedServers(userId: String): Flow<List<VpnServer>> {
        val path = "vpn_servers"
        return db.collection(path)
            .whereArrayContains("allowedUserIds", userId)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(VpnServer::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                logFlowError(error, OperationType.LIST, path, userId)
                throw error
            }
    }

    fun observeConnectionLogs(userId: String): Flow<List<ConnectionLog>> {
        val path = "users/$userId/connection_logs"
        return db.collection("users").document(userId).collection("connection_logs")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(40)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(ConnectionLog::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                logFlowError(error, OperationType.LIST, path, userId)
                throw error
            }
    }

    fun observeSystemConfig(): Flow<SystemConfig?> {
        val path = "system_settings/global"
        return db.collection("system_settings").document("global")
            .snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) null
                else snapshot.toObject(SystemConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                logFlowError(error, OperationType.GET, path, auth.currentUser?.uid ?: "")
                throw error
            }
    }

    suspend fun registerUserAndDevice(
        displayName: String,
        deviceId: String,
        deviceName: String,
        publicKey: String,
        preferredNetwork: String,
        isAdminAccount: Boolean,
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
        val path = "users/${uid ?: "unauthenticated"}"
        return try {
            val resolvedUid = requireUserId()
            val email = auth.currentUser?.email ?: "unknown@caithvpn.local"
            val cleanDisplayName = displayName.trim().ifBlank { "CAITHVPN Member" }.take(80)
            val cleanDeviceName = deviceName.trim().ifBlank { "Android Device" }.take(80)
            val cleanNetwork = preferredNetwork.trim().ifBlank { "WIFI" }.take(40)
            require(publicKey.length in 40..64) { "Invalid WireGuard public key" }

            val userRef = db.collection("users").document(resolvedUid)
            val existingUser = userRef.get().await()
            if (!existingUser.exists()) {
                val userPayload = mutableMapOf<String, Any>(
                    "userId" to resolvedUid,
                    "email" to email.take(200),
                    "displayName" to cleanDisplayName,
                    "accountStatus" to if (isAdminAccount) AccountStatus.ACTIVE.name else AccountStatus.PENDING.name,
                    "role" to if (isAdminAccount) UserRole.ADMIN.name else UserRole.USER.name,
                    "bandwidthLimitMbPerDay" to 0L,
                    "bytesUsedTotal" to 0L,
                    "preferredNetwork" to cleanNetwork,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                userRef.set(userPayload).await()
            }

            val deviceRef = userRef.collection("devices").document(deviceId)
            val existingDevice = deviceRef.get().await()
            if (!existingDevice.exists()) {
                val devicePayload = mapOf(
                    "userId" to resolvedUid,
                    "deviceName" to cleanDeviceName,
                    "publicKey" to publicKey,
                    "serverId" to "home_primary",
                    "peerStatus" to PeerStatus.PENDING_PROVISION.name,
                    "rxBytes" to 0L,
                    "txBytes" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                deviceRef.set(devicePayload).await()
            } else {
                deviceRef.update(
                    mapOf(
                        "deviceName" to cleanDeviceName,
                        "publicKey" to publicKey,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updatePreferredNetworkAndProfile(
        displayName: String,
        preferredNetwork: String,
    ): Result<Unit> {
        val path = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            db.collection("users").document(uid).update(
                mapOf(
                    "displayName" to displayName.trim().ifBlank { "CAITHVPN User" }.take(80),
                    "preferredNetwork" to preferredNetwork.trim().ifBlank { "WIFI" }.take(40),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateDevicePublicKey(
        deviceId: String,
        deviceName: String,
        newPublicKey: String,
    ): Result<Unit> {
        val path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/devices/$deviceId"
        return try {
            val uid = requireUserId()
            require(newPublicKey.length in 40..64) { "Invalid public key length" }
            db.collection("users").document(uid).collection("devices").document(deviceId).update(
                mapOf(
                    "deviceName" to deviceName.trim().ifBlank { "Android Device" }.take(80),
                    "publicKey" to newPublicKey,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun createConnectionLog(
        deviceId: String,
        serverId: String,
        serverName: String,
        assignedIp: String,
        networkType: String,
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: "unauthenticated"
        val docRef = db.collection("users").document(uid).collection("connection_logs").document()
        return try {
            val resolvedUid = requireUserId()
            val cleanRef = db.collection("users").document(resolvedUid).collection("connection_logs").document()
            val payload = mapOf(
                "userId" to resolvedUid,
                "deviceId" to deviceId,
                "serverId" to serverId.take(128),
                "serverName" to serverName.take(80),
                "assignedIp" to assignedIp.take(45),
                "networkType" to networkType.take(40),
                "sessionStatus" to "CONNECTED",
                "durationSeconds" to 0L,
                "rxBytes" to 0L,
                "txBytes" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            cleanRef.set(payload).await()
            Result.success(cleanRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateConnectionLog(
        logId: String,
        status: String,
        durationSeconds: Long,
        rxBytes: Long,
        txBytes: Long,
        errorMessage: String? = null,
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: "unauthenticated"
        val path = "users/$uid/connection_logs/$logId"
        return try {
            val resolvedUid = requireUserId()
            if (logId.isBlank()) return Result.success(Unit)
            val payload = mutableMapOf<String, Any>(
                "sessionStatus" to status,
                "durationSeconds" to durationSeconds.coerceAtLeast(0L),
                "rxBytes" to rxBytes.coerceAtLeast(0L),
                "txBytes" to txBytes.coerceAtLeast(0L),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (!errorMessage.isNullOrBlank()) {
                payload["errorMessage"] = errorMessage.take(400)
            }
            db.collection("users").document(resolvedUid)
                .collection("connection_logs").document(logId)
                .update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun syncSessionByteCounters(
        deviceId: String,
        rxBytes: Long,
        txBytes: Long,
        newTotalUserBytes: Long,
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: "unauthenticated"
        val path = "users/$uid/devices/$deviceId"
        return try {
            val resolvedUid = requireUserId()
            db.collection("users").document(resolvedUid)
                .collection("devices").document(deviceId)
                .update(
                    mapOf(
                        "rxBytes" to rxBytes.coerceAtLeast(0L),
                        "txBytes" to txBytes.coerceAtLeast(0L),
                        "lastHandshakeAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            db.collection("users").document(resolvedUid)
                .update(
                    mapOf(
                        "bytesUsedTotal" to newTotalUserBytes.coerceAtLeast(0L),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun reportConnectionError(
        deviceId: String,
        serverId: String,
        networkType: String,
        errorCode: String,
        errorMessage: String,
    ): Result<Unit> {
        val docRef = db.collection("connection_errors").document()
        return try {
            val uid = requireUserId()
            val payload = mapOf(
                "userId" to uid,
                "deviceId" to deviceId.ifBlank { "unknown" }.take(128),
                "serverId" to serverId.ifBlank { "unknown" }.take(128),
                "networkType" to networkType.ifBlank { "UNKNOWN" }.take(40),
                "errorCode" to errorCode.ifBlank { "ERROR" }.take(60),
                "errorMessage" to errorMessage.ifBlank { "Connection failed" }.take(500),
                "createdAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    private fun logFlowError(error: Throwable, op: OperationType, path: String, expectedUid: String) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val toLog = firestoreError ?: (error as? Exception) ?: return
        if (auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(toLog, op, path)
        }
    }

    companion object {
        val BOOTSTRAPPED_ADMIN_EMAILS = setOf(
            "nuafala2@gmail.com",
            "caithrocky4@gmail.com",
            "vilerocky@gmail.com",
        )
    }
}
