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
    private val dbProvider: () -> FirebaseFirestore?,
    private val authProvider: () -> FirebaseAuth? = { runCatching { Firebase.auth }.getOrNull() }
) {
    constructor(db: FirebaseFirestore, auth: FirebaseAuth = Firebase.auth) : this(
        dbProvider = { db },
        authProvider = { auth }
    )

    constructor(context: Context) : this(
        dbProvider = {
            runCatching {
                FirebaseFirestore.getInstance(
                    context.applicationContext.getString(R.string.firestore_database_id)
                )
            }.getOrNull()
        },
        authProvider = { runCatching { Firebase.auth }.getOrNull() }
    )

    companion object {
        private const val COLLECTION_APP_CONFIG = "app_config"
        private const val DOC_TELEGRAM = "telegram"
        val DEFAULT_TELEGRAM_CONFIG = TelegramChannelConfig(
            id = DOC_TELEGRAM,
            channelTitle = "AutoTask Official Channel",
            channelUrl = "https://t.me/rsmarketin",
            description = "Join our Telegram channel for latest APK updates & support.",
            requireJoinBeforeRun = false
        )
    }

    private fun requireUserId(): String {
        return authProvider()?.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in before accessing app configuration.")
    }

    fun observeTelegramConfig(userId: String = ""): Flow<TelegramChannelConfig> = flow {
        val db = dbProvider()
        val uid = authProvider()?.currentUser?.uid
        if (db == null || uid.isNullOrBlank() || (userId.isNotBlank() && uid != userId)) {
            emit(DEFAULT_TELEGRAM_CONFIG)
            return@flow
        }
        val path = "$COLLECTION_APP_CONFIG/$DOC_TELEGRAM"
        emitAll(
            db.collection(COLLECTION_APP_CONFIG)
                .document(DOC_TELEGRAM)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) {
                        DEFAULT_TELEGRAM_CONFIG
                    } else {
                        val parsed = snapshot.toObject(
                            TelegramChannelConfig::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ) ?: DEFAULT_TELEGRAM_CONFIG
                        if (parsed.hasConfiguredChannel()) parsed else DEFAULT_TELEGRAM_CONFIG
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    emit(DEFAULT_TELEGRAM_CONFIG)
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

            val db = dbProvider() ?: throw IllegalStateException("Firestore unavailable")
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
