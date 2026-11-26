package com.example.data

import android.content.Context
import com.example.R
import com.example.model.LicensePlan
import com.example.model.LicenseRecord
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom

class LicenseRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    companion object {
        const val BOOTSTRAP_ADMIN_EMAIL = "rkantitalukder@gmail.com"
        private val KEY_REGEX = Regex("^[a-zA-Z0-9_\\-]{8,64}$")
        private const val KEY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val secureRandom = SecureRandom()

        fun generateRandomKeyCode(prefix: String = "AUTO"): String {
            fun block(len: Int): String = buildString {
                repeat(len) {
                    append(KEY_ALPHABET[secureRandom.nextInt(KEY_ALPHABET.length)])
                }
            }
            return "$prefix-${block(4)}-${block(4)}-${block(4)}"
        }
    }

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing licenses.")
    }

    fun isCurrentUserBootstrappedAdmin(): Boolean {
        val user = auth.currentUser ?: return false
        return user.email.equals(BOOTSTRAP_ADMIN_EMAIL, ignoreCase = true) && user.isEmailVerified
    }

    suspend fun checkIsAdmin(userId: String): Boolean {
        if (isCurrentUserBootstrappedAdmin()) return true
        return try {
            val snap = db.collection("admins").document(userId).get().await()
            snap.exists()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    fun observeMyLicenses(userId: String): Flow<List<LicenseRecord>> = flow {
        val uid = requireUserId()
        require(uid == userId) { "Mismatched user ID for license observation." }
        val path = "licenses"
        emitAll(
            db.collection(path)
                .whereEqualTo("ownerUid", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        LicenseRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeAllLicensesAdmin(): Flow<List<LicenseRecord>> = flow {
        val uid = requireUserId()
        val path = "licenses"
        emitAll(
            db.collection(path)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        LicenseRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createLicenseKey(
        plan: LicensePlan,
        maxDevices: Int,
        note: String
    ): Result<LicenseRecord> {
        val keyCode = generateRandomKeyCode()
        val path = "licenses/$keyCode"
        return try {
            val uid = requireUserId()
            val clampedDevices = maxDevices.coerceIn(1, 10).toLong()
            val cleanNote = note.trim().take(120)

            val payload = buildMap<String, Any> {
                put("keyCode", keyCode)
                put("plan", plan.code)
                put("durationDays", plan.durationDays)
                put("status", "unused")
                put("maxDevices", clampedDevices)
                put("boundDeviceIds", emptyList<String>())
                put("ownerUid", "")
                put("ownerEmail", "")
                put("createdByUid", uid)
                put("expiresAtEpochMs", 0L)
                if (cleanNote.isNotEmpty()) {
                    put("note", cleanNote)
                }
                put("createdAt", FieldValue.serverTimestamp())
                put("updatedAt", FieldValue.serverTimestamp())
            }

            db.collection("licenses").document(keyCode).set(payload).await()
            Result.success(
                LicenseRecord(
                    id = keyCode,
                    keyCode = keyCode,
                    plan = plan.code,
                    durationDays = plan.durationDays,
                    status = "unused",
                    maxDevices = clampedDevices,
                    boundDeviceIds = emptyList(),
                    ownerUid = "",
                    ownerEmail = "",
                    createdByUid = uid,
                    expiresAtEpochMs = 0L,
                    note = cleanNote
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun activateLicenseKey(
        rawKeyCode: String,
        deviceId: String
    ): Result<LicenseRecord> {
        val keyCode = rawKeyCode.trim().uppercase()
        if (!KEY_REGEX.matches(keyCode)) {
            return Result.failure(
                IllegalArgumentException("Invalid key format. Expected e.g. AUTO-XXXX-XXXX-XXXX.")
            )
        }
        val cleanDeviceId = deviceId.trim().take(128)
        if (cleanDeviceId.isBlank()) {
            return Result.failure(IllegalArgumentException("Device identifier is unavailable."))
        }

        val path = "licenses/$keyCode"
        return try {
            val uid = requireUserId()
            val email = (auth.currentUser?.email ?: "").take(254)
            val docRef = db.collection("licenses").document(keyCode)
            val snapshot = docRef.get().await()

            if (!snapshot.exists()) {
                return Result.failure(IllegalArgumentException("License key does not exist."))
            }

            val record = snapshot.toObject(
                LicenseRecord::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: return Result.failure(IllegalStateException("Unable to read license record."))

            when (record.status) {
                "revoked" -> {
                    return Result.failure(IllegalStateException("This license key has been revoked."))
                }
                "unused" -> {
                    val nowMs = System.currentTimeMillis()
                    val expiresAt = if (record.durationDays <= 0L) {
                        0L
                    } else {
                        nowMs + record.durationDays * 24L * 60L * 60L * 1000L
                    }
                    val updates = mapOf(
                        "status" to "active",
                        "ownerUid" to uid,
                        "ownerEmail" to email,
                        "boundDeviceIds" to listOf(cleanDeviceId),
                        "expiresAtEpochMs" to expiresAt,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    docRef.update(updates).await()
                    Result.success(
                        record.copy(
                            status = "active",
                            ownerUid = uid,
                            ownerEmail = email,
                            boundDeviceIds = listOf(cleanDeviceId),
                            expiresAtEpochMs = expiresAt
                        )
                    )
                }
                "active" -> {
                    if (record.ownerUid != uid) {
                        return Result.failure(
                            IllegalStateException("License key is already activated on another account.")
                        )
                    }
                    if (record.isExpired()) {
                        return Result.failure(IllegalStateException("This license key has expired."))
                    }
                    if (record.boundDeviceIds.contains(cleanDeviceId)) {
                        return Result.success(record)
                    }
                    if (record.boundDeviceIds.size >= record.maxDevices) {
                        return Result.failure(
                            IllegalStateException(
                                "Device limit reached (${record.maxDevices} max). Ask admin to reset devices."
                            )
                        )
                    }
                    val nextDevices = record.boundDeviceIds + cleanDeviceId
                    docRef.update(
                        mapOf(
                            "boundDeviceIds" to nextDevices,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                    Result.success(record.copy(boundDeviceIds = nextDevices))
                }
                else -> Result.failure(IllegalStateException("Unsupported license status."))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            val msg = if (e is FirebaseFirestoreException &&
                e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
            ) {
                "License key is invalid, revoked, or already claimed by another user."
            } else {
                e.localizedMessage ?: "Failed to verify license key."
            }
            Result.failure(IllegalStateException(msg, e))
        }
    }

    suspend fun updateLicenseStatusAdmin(keyCode: String, newStatus: String): Result<Unit> {
        val path = "licenses/$keyCode"
        return try {
            requireUserId()
            require(newStatus in listOf("unused", "active", "revoked")) { "Invalid status" }
            db.collection("licenses").document(keyCode)
                .update(
                    mapOf(
                        "status" to newStatus,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun resetLicenseDevicesAdmin(keyCode: String): Result<Unit> {
        val path = "licenses/$keyCode"
        return try {
            requireUserId()
            db.collection("licenses").document(keyCode)
                .update(
                    mapOf(
                        "boundDeviceIds" to emptyList<String>(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteLicenseAdmin(keyCode: String): Result<Unit> {
        val path = "licenses/$keyCode"
        return try {
            requireUserId()
            db.collection("licenses").document(keyCode).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}
