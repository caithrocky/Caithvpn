package com.example.data

import com.example.vpn.OfflinePeerPass
import com.example.vpn.WireGuardConfigBuilder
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

class AdminRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
) {
    private fun requireAdminIdentity(): Pair<String, String> {
        val user = auth.currentUser
            ?: throw IllegalStateException("Admin must be signed in with Google.")
        return user.uid to (user.email ?: "admin@caithvpn.local")
    }

    fun observeAllUsers(): Flow<List<UserAccount>> =
        db.collection("users")
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(UserAccount::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedBy { it.createdAt?.seconds ?: Long.MAX_VALUE }
            }
            .catch { error ->
                logFlowError(error, OperationType.LIST, "users")
                throw error
            }

    fun observeAllServers(): Flow<List<VpnServer>> =
        db.collection("vpn_servers")
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(VpnServer::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                logFlowError(error, OperationType.LIST, "vpn_servers")
                throw error
            }

    fun observeUserDevices(targetUserId: String): Flow<List<DevicePeer>> =
        db.collection("users").document(targetUserId).collection("devices")
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(DevicePeer::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                logFlowError(error, OperationType.LIST, "users/$targetUserId/devices")
                throw error
            }

    fun observeConnectionErrors(): Flow<List<ConnectionErrorEvent>> =
        db.collection("connection_errors")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(40)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(ConnectionErrorEvent::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                logFlowError(error, OperationType.LIST, "connection_errors")
                throw error
            }

    fun observeAuditLogs(): Flow<List<AuditLog>> =
        db.collection("audit_logs")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(50)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(AuditLog::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                logFlowError(error, OperationType.LIST, "audit_logs")
                throw error
            }

    suspend fun approveAndProvisionUser(
        targetUserId: String,
        targetDeviceId: String?,
        serverId: String,
        preferredIp: String? = null,
    ): Result<String> {
        val path = "users/$targetUserId"
        return try {
            val (actorUid, actorEmail) = requireAdminIdentity()

            val configSnap = db.collection("system_settings").document("global").get().await()
            val maxUsers = (configSnap.getLong("maxUsers") ?: 10L).toInt().coerceIn(1, 250)

            val allUsers = db.collection("users").get().await()
                .toObjects(UserAccount::class.java)
            val activeUsers = allUsers.filter { it.parsedStatus == AccountStatus.ACTIVE && it.userId != targetUserId }
            if (activeUsers.size >= maxUsers) {
                return Result.failure(
                    IllegalStateException("Maximum user capacity ($maxUsers) reached. Increase max users or disable an account first.")
                )
            }

            val usedIps = allUsers.mapNotNull { user ->
                if (user.userId == targetUserId) null else user.assignedIp
            }.toMutableSet()

            val targetUserDoc = allUsers.firstOrNull { it.userId == targetUserId }
            val existingUserIp = targetUserDoc?.assignedIp
            val allocatedIp = when {
                !preferredIp.isNullOrBlank() -> {
                    val clean = preferredIp.trim().substringBefore("/")
                    require(WireGuardConfigBuilder.isValidAssignedIpv4(clean)) {
                        "IP $clean must be inside 10.20.0.2–10.20.0.254"
                    }
                    require(clean !in usedIps) { "IP $clean is already assigned to another user." }
                    clean
                }
                !existingUserIp.isNullOrBlank() && existingUserIp !in usedIps -> {
                    existingUserIp
                }
                else -> {
                    WireGuardConfigBuilder.allocateNextAvailableIp(usedIps, maxUsers)
                        ?: return Result.failure(IllegalStateException("No free VPN IPs left in 10.20.0.2–10.20.0.${1 + maxUsers}"))
                }
            }

            val resolvedServerId = serverId.ifBlank { "home_primary" }
            val serverRef = db.collection("vpn_servers").document(resolvedServerId)
            val serverSnap = serverRef.get().await()

            val userRef = db.collection("users").document(targetUserId)
            userRef.update(
                mapOf(
                    "accountStatus" to AccountStatus.ACTIVE.name,
                    "assignedIp" to allocatedIp,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()

            val devicesSnap = userRef.collection("devices").get().await()
            val targetDevices = if (!targetDeviceId.isNullOrBlank()) {
                devicesSnap.documents.filter { it.id == targetDeviceId }
            } else {
                devicesSnap.documents
            }
            for (devDoc in targetDevices) {
                devDoc.reference.update(
                    mapOf(
                        "assignedIp" to allocatedIp,
                        "serverId" to resolvedServerId,
                        "peerStatus" to PeerStatus.ACTIVE.name,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            if (serverSnap.exists()) {
                val existingAllowed = (serverSnap.get("allowedUserIds") as? List<*>)
                    ?.filterIsInstance<String>()
                    ?.toMutableSet()
                    ?: mutableSetOf()
                existingAllowed.add(targetUserId)
                serverRef.update(
                    mapOf(
                        "allowedUserIds" to existingAllowed.toList().take(50),
                        "activePeersCount" to existingAllowed.size.toLong(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            writeAuditLog(
                actorUid = actorUid,
                actorEmail = actorEmail,
                action = "PROVISION_USER",
                targetUserId = targetUserId,
                details = "Approved user and allocated VPN IP $allocatedIp on server $resolvedServerId",
            )
            Result.success(allocatedIp)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun createOrPreprovisionAccount(
        accountId: String,
        email: String,
        displayName: String,
        bandwidthLimitMbPerDay: Long,
        activateImmediately: Boolean,
        serverId: String,
    ): Result<Unit> {
        val cleanId = accountId.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(64)
        val path = "users/$cleanId"
        return try {
            val (actorUid, actorEmail) = requireAdminIdentity()
            require(cleanId.isNotBlank()) { "Account ID cannot be blank" }
            require(email.contains("@")) { "Valid email address required" }

            val allUsers = db.collection("users").get().await().toObjects(UserAccount::class.java)
            val configSnap = db.collection("system_settings").document("global").get().await()
            val maxUsers = (configSnap.getLong("maxUsers") ?: 10L).toInt().coerceIn(1, 250)

            val usedIps = allUsers.mapNotNull { it.assignedIp }.toSet()
            val allocatedIp = if (activateImmediately) {
                val activeCount = allUsers.count { it.parsedStatus == AccountStatus.ACTIVE }
                if (activeCount >= maxUsers) {
                    return Result.failure(IllegalStateException("Max users ($maxUsers) reached."))
                }
                WireGuardConfigBuilder.allocateNextAvailableIp(usedIps, maxUsers)
            } else null

            val payload = mutableMapOf<String, Any>(
                "userId" to cleanId,
                "email" to email.trim().take(200),
                "displayName" to displayName.trim().ifBlank { email.substringBefore("@") }.take(80),
                "accountStatus" to if (activateImmediately) AccountStatus.ACTIVE.name else AccountStatus.PENDING.name,
                "role" to UserRole.USER.name,
                "bandwidthLimitMbPerDay" to bandwidthLimitMbPerDay.coerceAtLeast(0L),
                "bytesUsedTotal" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (allocatedIp != null) {
                payload["assignedIp"] = allocatedIp
            }

            db.collection("users").document(cleanId).set(payload).await()
            if (activateImmediately) {
                val resolvedServerId = serverId.ifBlank { "home_primary" }
                val serverRef = db.collection("vpn_servers").document(resolvedServerId)
                val serverSnap = serverRef.get().await()
                if (serverSnap.exists()) {
                    val allowed = (serverSnap.get("allowedUserIds") as? List<*>)
                        ?.filterIsInstance<String>()
                        ?.toMutableSet()
                        ?: mutableSetOf()
                    allowed.add(cleanId)
                    serverRef.update(
                        mapOf(
                            "allowedUserIds" to allowed.toList().take(50),
                            "activePeersCount" to allowed.size.toLong(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                    ).await()
                }
            }

            writeAuditLog(
                actorUid = actorUid,
                actorEmail = actorEmail,
                action = "ADMIN_CREATE_ACCOUNT",
                targetUserId = cleanId,
                details = "Created account for ${email.trim()} (status=${if (activateImmediately) "ACTIVE" else "PENDING"})",
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun setUserDisabled(targetUserId: String, disabled: Boolean, serverId: String): Result<Unit> {
        val path = "users/$targetUserId"
        return try {
            val (actorUid, actorEmail) = requireAdminIdentity()
            val newStatus = if (disabled) AccountStatus.DISABLED.name else AccountStatus.ACTIVE.name
            db.collection("users").document(targetUserId).update(
                mapOf(
                    "accountStatus" to newStatus,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()

            val devicesSnap = db.collection("users").document(targetUserId).collection("devices").get().await()
            for (dev in devicesSnap.documents) {
                dev.reference.update(
                    mapOf(
                        "peerStatus" to if (disabled) PeerStatus.REVOKED.name else PeerStatus.ACTIVE.name,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            val resolvedServerId = serverId.ifBlank { "home_primary" }
            val serverRef = db.collection("vpn_servers").document(resolvedServerId)
            val serverSnap = serverRef.get().await()
            if (serverSnap.exists()) {
                val allowed = (serverSnap.get("allowedUserIds") as? List<*>)
                    ?.filterIsInstance<String>()
                    ?.toMutableSet()
                    ?: mutableSetOf()
                if (disabled) allowed.remove(targetUserId) else allowed.add(targetUserId)
                serverRef.update(
                    mapOf(
                        "allowedUserIds" to allowed.toList().take(50),
                        "activePeersCount" to allowed.size.toLong(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            writeAuditLog(
                actorUid = actorUid,
                actorEmail = actorEmail,
                action = if (disabled) "DISABLE_USER" else "ENABLE_USER",
                targetUserId = targetUserId,
                details = "Changed account status to $newStatus",
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun revokeDevicePeer(targetUserId: String, deviceId: String, serverId: String): Result<Unit> {
        val path = "users/$targetUserId/devices/$deviceId"
        return try {
            val (actorUid, actorEmail) = requireAdminIdentity()
            db.collection("users").document(targetUserId)
                .collection("devices").document(deviceId)
                .update(
                    mapOf(
                        "peerStatus" to PeerStatus.REVOKED.name,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()

            val remainingActive = db.collection("users").document(targetUserId)
                .collection("devices").get().await()
                .toObjects(DevicePeer::class.java)
                .any { it.id != deviceId && it.parsedStatus == PeerStatus.ACTIVE }

            if (!remainingActive) {
                val resolvedServerId = serverId.ifBlank { "home_primary" }
                val serverRef = db.collection("vpn_servers").document(resolvedServerId)
                val serverSnap = serverRef.get().await()
                if (serverSnap.exists()) {
                    val allowed = (serverSnap.get("allowedUserIds") as? List<*>)
                        ?.filterIsInstance<String>()
                        ?.toMutableSet()
                        ?: mutableSetOf()
                    allowed.remove(targetUserId)
                    serverRef.update(
                        mapOf(
                            "allowedUserIds" to allowed.toList().take(50),
                            "activePeersCount" to allowed.size.toLong(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                    ).await()
                }
            }

            writeAuditLog(
                actorUid = actorUid,
                actorEmail = actorEmail,
                action = "REVOKE_PEER",
                targetUserId = targetUserId,
                details = "Revoked peer configuration for device $deviceId",
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun setUserBandwidthLimit(targetUserId: String, limitMbPerDay: Long): Result<Unit> {
        val path = "users/$targetUserId"
        return try {
            val (actorUid, actorEmail) = requireAdminIdentity()
            db.collection("users").document(targetUserId).update(
                mapOf(
                    "bandwidthLimitMbPerDay" to limitMbPerDay.coerceIn(0L, 1_048_576L),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            writeAuditLog(
                actorUid = actorUid,
                actorEmail = actorEmail,
                action = "SET_BANDWIDTH_LIMIT",
                targetUserId = targetUserId,
                details = "Updated daily bandwidth cap to ${limitMbPerDay}MB (0=unlimited)",
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun upsertVpnServer(
        serverId: String,
        name: String,
        region: String,
        endpointHost: String,
        listenPort: Int,
        serverPublicKey: String,
        dnsServers: String,
        mtu: Int,
        serverStatus: ServerStatus,
        reachabilityNote: String,
        maxPeers: Int,
    ): Result<Unit> {
        val cleanId = serverId.trim().ifBlank { "home_primary" }
        val path = "vpn_servers/$cleanId"
        return try {
            val (actorUid, actorEmail) = requireAdminIdentity()
            require(WireGuardConfigBuilder.isValidWireGuardKey(serverPublicKey)) {
                "Server public key must be a valid 44-character Base64 Curve25519 key"
            }
            require(listenPort in 1024..65535) { "Port must be between 1024 and 65535" }
            require(endpointHost.trim().length >= 3) { "Endpoint host/IP is required" }

            val serverRef = db.collection("vpn_servers").document(cleanId)
            val existingSnap = serverRef.get().await()
            if (!existingSnap.exists()) {
                val payload = mutableMapOf<String, Any>(
                    "ownerId" to actorUid,
                    "name" to name.trim().ifBlank { "Home Fiber Gateway" }.take(60),
                    "region" to region.trim().ifBlank { "Home Wi-Fi" }.take(60),
                    "endpointHost" to endpointHost.trim().take(120),
                    "listenPort" to listenPort.toLong(),
                    "serverPublicKey" to serverPublicKey.trim(),
                    "dnsServers" to dnsServers.trim().ifBlank { "1.1.1.1, 9.9.9.9" }.take(120),
                    "mtu" to mtu.coerceIn(1280, 1500).toLong(),
                    "subnetCidr" to "10.20.0.0/24",
                    "serverStatus" to serverStatus.name,
                    "reachabilityNote" to reachabilityNote.trim().take(300),
                    "activePeersCount" to 1L,
                    "maxPeers" to maxPeers.coerceIn(1, 250).toLong(),
                    "allowedUserIds" to listOf(actorUid),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ).filterValues { it != "" || it !is String || true }
                serverRef.set(payload).await()
            } else {
                val updates = mutableMapOf<String, Any>(
                    "name" to name.trim().ifBlank { "Home Fiber Gateway" }.take(60),
                    "region" to region.trim().ifBlank { "Home Wi-Fi" }.take(60),
                    "endpointHost" to endpointHost.trim().take(120),
                    "listenPort" to listenPort.toLong(),
                    "serverPublicKey" to serverPublicKey.trim(),
                    "dnsServers" to dnsServers.trim().ifBlank { "1.1.1.1, 9.9.9.9" }.take(120),
                    "mtu" to mtu.coerceIn(1280, 1500).toLong(),
                    "serverStatus" to serverStatus.name,
                    "reachabilityNote" to reachabilityNote.trim().take(300),
                    "maxPeers" to maxPeers.coerceIn(1, 250).toLong(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                serverRef.update(updates).await()
            }

            writeAuditLog(
                actorUid = actorUid,
                actorEmail = actorEmail,
                action = "UPSERT_SERVER",
                targetUserId = cleanId,
                details = "Configured WireGuard server ${endpointHost.trim()}:$listenPort ($serverStatus)",
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun generateOfflinePeerPass(
        label: String,
        server: VpnServer,
        bandwidthLimitMbPerDay: Long,
    ): Result<OfflinePeerPass> {
        val cleanLabel = label.trim().ifBlank { "Friend Device" }.take(80)
        val slug = cleanLabel.lowercase().replace(Regex("[^a-z0-9]"), "_").take(24).ifBlank { "peer" }
        val peerUserId = "offline_${slug}_${System.currentTimeMillis() % 100000}"
        val deviceId = "dev_${slug}_${System.currentTimeMillis() % 100000}"
        val path = "users/$peerUserId"
        return try {
            val (actorUid, actorEmail) = requireAdminIdentity()
            require(server.endpointHost.isNotBlank() && WireGuardConfigBuilder.isValidWireGuardKey(server.serverPublicKey)) {
                "Configure your WireGuard server endpoint and public key in 'Server & Limits' before generating offline passes."
            }

            val configSnap = db.collection("system_settings").document("global").get().await()
            val maxUsers = (configSnap.getLong("maxUsers") ?: 10L).toInt().coerceIn(1, 250)

            val allUsers = db.collection("users").get().await().toObjects(UserAccount::class.java)
            val activeCount = allUsers.count { it.parsedStatus == AccountStatus.ACTIVE }
            if (activeCount >= maxUsers) {
                return Result.failure(IllegalStateException("Maximum user capacity ($maxUsers) reached."))
            }

            val usedIps = allUsers.mapNotNull { it.assignedIp }.toSet()
            val assignedIp = WireGuardConfigBuilder.allocateNextAvailableIp(usedIps, maxUsers)
                ?: return Result.failure(IllegalStateException("No free VPN IPs left in 10.20.0.2–10.20.0.${1 + maxUsers}"))

            val keyPair = WireGuardConfigBuilder.generateKeyPair()
            val publicKey = keyPair.publicKey.toBase64()
            val privateKey = keyPair.privateKey.toBase64()

            val userRef = db.collection("users").document(peerUserId)
            userRef.set(
                mapOf(
                    "userId" to peerUserId,
                    "email" to "$peerUserId@offline.caithvpn.local",
                    "displayName" to cleanLabel,
                    "accountStatus" to AccountStatus.ACTIVE.name,
                    "role" to UserRole.USER.name,
                    "assignedIp" to assignedIp,
                    "bandwidthLimitMbPerDay" to bandwidthLimitMbPerDay.coerceIn(0L, 1_048_576L),
                    "bytesUsedTotal" to 0L,
                    "preferredNetwork" to "WIFI",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()

            userRef.collection("devices").document(deviceId).set(
                mapOf(
                    "userId" to peerUserId,
                    "deviceName" to cleanLabel,
                    "publicKey" to publicKey,
                    "assignedIp" to assignedIp,
                    "serverId" to server.id,
                    "peerStatus" to PeerStatus.ACTIVE.name,
                    "rxBytes" to 0L,
                    "txBytes" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()

            val serverRef = db.collection("vpn_servers").document(server.id)
            val serverSnap = serverRef.get().await()
            if (serverSnap.exists()) {
                val allowed = (serverSnap.get("allowedUserIds") as? List<*>)
                    ?.filterIsInstance<String>()
                    ?.toMutableSet()
                    ?: mutableSetOf()
                allowed.add(peerUserId)
                serverRef.update(
                    mapOf(
                        "allowedUserIds" to allowed.toList().take(50),
                        "activePeersCount" to allowed.size.toLong(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            writeAuditLog(
                actorUid = actorUid,
                actorEmail = actorEmail,
                action = "GENERATE_OFFLINE_PASS",
                targetUserId = peerUserId,
                details = "Generated offline pass for '$cleanLabel' ($assignedIp) on ${server.id}",
            )

            Result.success(
                OfflinePeerPass(
                    deviceId = deviceId,
                    label = cleanLabel,
                    assignedIp = assignedIp,
                    clientPrivateKeyBase64 = privateKey,
                    clientPublicKeyBase64 = publicKey,
                    serverId = server.id,
                    serverName = server.name.ifBlank { "CAITHVPN Gateway" },
                    endpointHost = server.endpointHost,
                    listenPort = server.listenPort.toInt(),
                    serverPublicKey = server.serverPublicKey,
                    dnsServers = server.dnsServers.ifBlank { "1.1.1.1, 9.9.9.9" },
                    mtu = server.mtu.toInt().coerceIn(1280, 1500),
                    blockIpv6Leaks = true,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun setInternetReleased(
        released: Boolean,
        serverId: String,
    ): Result<String> {
        val path = "system_settings/global"
        return try {
            val (actorUid, actorEmail) = requireAdminIdentity()
            val ref = db.collection("system_settings").document("global")
            val snap = ref.get().await()

            if (!snap.exists()) {
                ref.set(
                    mapOf(
                        "maxUsers" to 10L,
                        "subnetCidr" to "10.20.0.0/24",
                        "serverVpnIp" to "10.20.0.1",
                        "defaultListenPort" to 51820L,
                        "defaultDns" to "1.1.1.1, 9.9.9.9",
                        "allowPublicSignup" to !released,
                        "internetReleased" to released,
                        "releasedByEmail" to actorEmail.take(200),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            } else {
                val updates = mutableMapOf<String, Any>(
                    "internetReleased" to released,
                    "releasedByEmail" to actorEmail.take(200),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                if (released) {
                    // When admin releases internet, lock public sign-ups so peers connect via passes.
                    updates["allowPublicSignup"] = false
                }
                ref.update(updates).await()
            }

            val resolvedServerId = serverId.ifBlank { "home_primary" }
            val serverRef = db.collection("vpn_servers").document(resolvedServerId)
            val serverSnap = serverRef.get().await()
            var gatewayReady = false
            var serverName = resolvedServerId

            if (serverSnap.exists()) {
                val host = serverSnap.getString("endpointHost").orEmpty()
                val pubKey = serverSnap.getString("serverPublicKey").orEmpty()
                serverName = serverSnap.getString("name").orEmpty().ifBlank { resolvedServerId }
                gatewayReady = host.isNotBlank() && WireGuardConfigBuilder.isValidWireGuardKey(pubKey)
                val nextStatus = if (released) {
                    if (gatewayReady) ServerStatus.ONLINE.name else ServerStatus.UNVERIFIED.name
                } else {
                    ServerStatus.OFFLINE.name
                }
                serverRef.update(
                    mapOf(
                        "serverStatus" to nextStatus,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            writeAuditLog(
                actorUid = actorUid,
                actorEmail = actorEmail,
                action = if (released) "RELEASE_INTERNET" else "HOLD_INTERNET",
                targetUserId = resolvedServerId,
                details = if (released) {
                    "Admin released Wi-Fi internet gateway (public sign-ups locked, gatewayReady=$gatewayReady)"
                } else {
                    "Admin paused community Wi-Fi internet release"
                },
            )

            val summary = when {
                released && gatewayReady ->
                    "Internet RELEASED on '$serverName'. Offline Peer Pass users can connect freely now."
                released ->
                    "Internet RELEASED & public sign-ups locked. Add your Ubuntu WireGuard host/key in Server & Limits or share your phone's Wi-Fi Hotspot for nearby friends."
                else ->
                    "Internet sharing PAUSED by admin."
            }
            Result.success(summary)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateSystemConfig(
        maxUsers: Int,
        defaultListenPort: Int,
        defaultDns: String,
        provisioningEndpointUrl: String,
        allowPublicSignup: Boolean,
    ): Result<Unit> {
        val path = "system_settings/global"
        return try {
            val (actorUid, actorEmail) = requireAdminIdentity()
            val ref = db.collection("system_settings").document("global")
            val snap = ref.get().await()
            val payload = mutableMapOf<String, Any>(
                "maxUsers" to maxUsers.coerceIn(1, 250).toLong(),
                "subnetCidr" to "10.20.0.0/24",
                "serverVpnIp" to "10.20.0.1",
                "defaultListenPort" to defaultListenPort.coerceIn(1024, 65535).toLong(),
                "defaultDns" to defaultDns.trim().ifBlank { "1.1.1.1, 9.9.9.9" }.take(120),
                "allowPublicSignup" to allowPublicSignup,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (provisioningEndpointUrl.isNotBlank()) {
                payload["provisioningEndpointUrl"] = provisioningEndpointUrl.trim().take(300)
            }
            if (!snap.exists()) {
                payload["internetReleased"] = false
                ref.set(payload).await()
            } else {
                ref.update(payload).await()
            }
            writeAuditLog(
                actorUid = actorUid,
                actorEmail = actorEmail,
                action = "UPDATE_SYSTEM_CONFIG",
                targetUserId = "global",
                details = "Updated maxUsers=$maxUsers, port=$defaultListenPort, allowPublicSignup=$allowPublicSignup",
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    private suspend fun writeAuditLog(
        actorUid: String,
        actorEmail: String,
        action: String,
        targetUserId: String,
        details: String,
    ) {
        val ref = db.collection("audit_logs").document()
        runCatching {
            ref.set(
                mapOf(
                    "actorUid" to actorUid,
                    "actorEmail" to actorEmail.take(200),
                    "action" to action.take(80),
                    "targetUserId" to targetUserId.take(128),
                    "details" to details.take(500),
                    "createdAt" to FieldValue.serverTimestamp(),
                )
            ).await()
        }.onFailure { err ->
            handleFirestoreError(err, OperationType.CREATE, ref.path)
        }
    }

    private fun logFlowError(error: Throwable, op: OperationType, path: String) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val toLog = firestoreError ?: (error as? Exception) ?: return
        handleFirestoreError(toLog, op, path)
    }
}
