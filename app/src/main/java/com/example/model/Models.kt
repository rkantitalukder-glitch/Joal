package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import kotlin.random.Random

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class LicensePlan(
    val code: String,
    val label: String,
    val durationDays: Long
) {
    SEVEN_DAYS("7D", "7 Days", 7L),
    THIRTY_DAYS("30D", "30 Days", 30L),
    NINETY_DAYS("90D", "90 Days", 90L),
    LIFETIME("LIFETIME", "Lifetime", 0L);

    companion object {
        fun fromCode(code: String): LicensePlan =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: THIRTY_DAYS
    }
}

@Keep
@IgnoreExtraProperties
data class LicenseRecord(
    @DocumentId val id: String = "",
    val keyCode: String = "",
    val plan: String = "30D",
    val durationDays: Long = 30L,
    val status: String = "unused",
    val maxDevices: Long = 1L,
    val boundDeviceIds: List<String> = emptyList(),
    val ownerUid: String = "",
    val ownerEmail: String = "",
    val createdByUid: String = "",
    val expiresAtEpochMs: Long = 0L,
    val note: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        return status == "active" && expiresAtEpochMs > 0L && nowMs > expiresAtEpochMs
    }

    fun isUsableOnDevice(deviceId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        return status == "active" &&
            !isExpired(nowMs) &&
            (boundDeviceIds.contains(deviceId) || boundDeviceIds.size < maxDevices)
    }

    fun remainingDaysLabel(nowMs: Long = System.currentTimeMillis()): String {
        if (status == "revoked") return "Revoked"
        if (status == "unused") return "Unused (${LicensePlan.fromCode(plan).label})"
        if (expiresAtEpochMs == 0L) return "Lifetime Active"
        val diffMs = expiresAtEpochMs - nowMs
        if (diffMs <= 0L) return "Expired"
        val days = (diffMs / (24L * 60L * 60L * 1000L)).coerceAtLeast(1L)
        return "$days day(s) left"
    }
}

enum class Country2Fa(
    val code: String,
    val displayName: String,
    val dialCode: String,
    val searchTerm: String
) {
    BD("BD", "Bangladesh", "+880", "Bangladesh"),
    US("US", "United States", "+1", "United States"),
    CA("CA", "Canada", "+1", "Canada"),
    JP("JP", "Japan", "+81", "Japan");

    fun generatePhone(): String {
        return when (this) {
            US -> {
                val areas = listOf(
                    "201", "202", "206", "212", "213", "214", "305", "310",
                    "312", "347", "404", "415", "469", "512", "617", "646",
                    "702", "713", "718", "818", "917", "929"
                )
                val area = areas.random()
                var exchange = "${Random.nextInt(2, 10)}${Random.nextInt(0, 10)}${Random.nextInt(0, 10)}"
                if (exchange == "555" || exchange.endsWith("11")) {
                    exchange = "${Random.nextInt(2, 10)}${Random.nextInt(2, 9)}${Random.nextInt(2, 10)}"
                }
                val sub = Random.nextInt(1000, 10000).toString()
                "$area$exchange$sub"
            }
            CA -> {
                val areas = listOf(
                    "416", "437", "647", "514", "438", "604", "778", "403",
                    "587", "613", "905", "289", "519", "204", "306", "902"
                )
                val area = areas.random()
                var exchange = "${Random.nextInt(2, 10)}${Random.nextInt(0, 10)}${Random.nextInt(0, 10)}"
                if (exchange == "555" || exchange.endsWith("11")) {
                    exchange = "${Random.nextInt(2, 10)}${Random.nextInt(2, 9)}${Random.nextInt(2, 10)}"
                }
                val sub = Random.nextInt(1000, 10000).toString()
                "$area$exchange$sub"
            }
            JP -> {
                val prefix = listOf("90", "80", "70").random()
                "$prefix${Random.nextInt(10000000, 100000000)}"
            }
            BD -> "019${Random.nextInt(10000000, 100000000)}"
        }
    }

    companion object {
        fun fromCode(code: String?): Country2Fa =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: BD
    }
}

enum class AutomationStep(val key: String, val label: String) {
    IDLE("idle", "Idle"),
    STARTING("starting", "Preparing clean session"),
    OPEN_META("open_meta", "Opening meta.ai"),
    CLICK_LOGIN("click_login", "Clicking Log in"),
    CLICK_MOBILE_OPTION("click_mobile_option", "Selecting mobile/email"),
    FILL_EMAIL("fill_email", "Generating & filling TempMail"),
    CLICK_CONTINUE_META("click_continue_meta", "Continuing signup"),
    FILL_DOB_PASSWORD("fill_dob_password", "Setting DOB & password"),
    CLICK_CONTINUE_META2("click_continue_meta2", "Confirming DOB & password"),
    FILL_USERNAME("fill_username", "Filling profile details"),
    CLICK_CONTINUE_META3("click_continue_meta3", "Confirming Meta account"),
    CONFIRM_ACCOUNT_CHECK("confirm_account_check", "Verifying account page"),
    OPEN_MUSE("open_muse", "Opening muse.ai"),
    FILL_MUSE_EMAIL("fill_muse_email", "Filling Muse email"),
    CLICK_CONTINUE_MUSE("click_continue_muse", "Submitting Muse email"),
    FILL_MUSE_CODE("fill_muse_code", "Polling & verifying OTP"),
    WAITLIST_CHECK("waitlist_check", "Checking Muse waitlist"),
    OPEN_2FA_URL("open_2fa_url", "Opening Accounts Center 2FA"),
    CLICK_GET_STARTED("click_get_started", "Starting 2FA setup"),
    CLICK_SMS_WHATSAPP("click_sms_whatsapp", "Selecting SMS / WhatsApp"),
    CLICK_CONTINUE_2FA("click_continue_2fa", "Continuing 2FA method"),
    FILL_PHONE_2FA("fill_phone_2fa", "Filling 2FA phone number"),
    CLICK_NEXT_2FA("click_next_2fa", "Submitting 2FA phone"),
    OPEN_CONTACT_POINTS("open_contact_points", "Opening Contact Info"),
    CLICK_ADD_CONTACT("click_add_contact", "Adding new contact"),
    CLICK_ADD_MOBILE("click_add_mobile", "Selecting Add mobile"),
    FILL_PHONE_CONTACT("fill_phone_contact", "Submitting contact phone"),
    CLICK_EMAIL_CONTACT("click_email_contact", "Selecting email to remove"),
    CLICK_DELETE_EMAIL_OPTION("click_delete_email_option", "Opening delete email"),
    CONFIRM_DELETE_EMAIL("confirm_delete_email", "Confirming email deletion"),
    RELOGIN_AFTER_DELETE("relogin_after_delete", "Re-authenticating session"),
    SAVE_CREDENTIALS("save_credentials", "Saving account record"),
    CLEAR_AND_NEXT("clear_and_next", "Wiping cookies & cooling down")
}

data class SavedAccountRecord(
    val phone: String,
    val password: String,
    val username: String,
    val email: String = "",
    val country: String = "BD",
    val dob: String = "06/15/1999",
    val createdAtIso: String = ""
)

data class AutomationLogEntry(
    val id: Long,
    val timestamp: String,
    val message: String,
    val isError: Boolean = false
)
