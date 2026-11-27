package com.example.data

import android.content.Context
import com.example.R
import com.example.model.TelegramChannelConfig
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

class TelegramConfigRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    companion object {
        private const val COLLECTION_APP_CONFIG = "app_config"
        private const val DOC_TELEGRAM = "telegram"
    }

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in before accessing app configuration.")
    }

    fun observeTelegramConfig(userId: String): Flow<TelegramChannelConfig> = flow {
        val uid = requireUserId()
        require(uid == userId) { "Mismatched user ID for Telegram config observation." }
        val path = "$COLLECTION_APP_CONFIG/$DOC_TELEGRAM"
        emitAll(
            db.collection(COLLECTION_APP_CONFIG)
                .document(DOC_TELEGRAM)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) {
                        TelegramChannelConfig()
                    } else {
                        snapshot.toObject(
                            TelegramChannelConfig::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ) ?: TelegramChannelConfig()
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    emit(TelegramChannelConfig())
                }
        )
    }

    suspend fun saveTelegramConfig(
        channelTitle: String,
        rawChannelUrl: String,
        description: String,
        requireJoinBeforeRun: Boolean
    ): Result<TelegramChannelConfig> {
        val path = "$COLLECTION_APP_CONFIG/$DOC_TELEGRAM"
        return try {
            val uid = requireUserId()
            val cleanTitle = channelTitle.trim()
                .ifBlank { "AutoTask Official Channel" }
                .take(80)
            val trimmedUrl = rawChannelUrl.trim()
            val normalizedUrl = if (trimmedUrl.isEmpty()) {
                ""
            } else {
                TelegramChannelConfig.normalizeTelegramUrl(trimmedUrl)
                    .also { parsed ->
                        if (parsed.isBlank()) {
                            return Result.failure(
                                IllegalArgumentException(
                                    "Enter a valid Telegram link (e.g. https://t.me/channel or @channel)."
                                )
                            )
                        }
                    }
            }.take(200)
            val cleanDesc = description.trim()
                .ifBlank { "Join our Telegram channel for latest APK updates, license keys & support." }
                .take(240)

            val payload = mapOf(
                "channelTitle" to cleanTitle,
                "channelUrl" to normalizedUrl,
                "description" to cleanDesc,
                "requireJoinBeforeRun" to requireJoinBeforeRun,
                "updatedByUid" to uid,
                "updatedAt" to FieldValue.serverTimestamp()
            )

            db.collection(COLLECTION_APP_CONFIG)
                .document(DOC_TELEGRAM)
                .set(payload)
                .await()

            Result.success(
                TelegramChannelConfig(
                    id = DOC_TELEGRAM,
                    channelTitle = cleanTitle,
                    channelUrl = normalizedUrl,
                    description = cleanDesc,
                    requireJoinBeforeRun = requireJoinBeforeRun,
                    updatedByUid = uid
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }
}
