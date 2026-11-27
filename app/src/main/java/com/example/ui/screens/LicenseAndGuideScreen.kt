package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Brush
import com.example.R
import com.example.model.LicenseRecord
import com.example.model.TelegramChannelConfig
import com.example.ui.components.TelegramChannelCard
import com.example.ui.theme.MidnightBg
import com.example.ui.theme.MidnightDeep
import com.example.ui.theme.MidnightOutline
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.MidnightSurfaceElevated

@Composable
fun LicenseAndGuideScreen(
    activeLicense: LicenseRecord?,
    userEmail: String,
    deviceId: String,
    isAdmin: Boolean = false,
    telegramConfig: TelegramChannelConfig = TelegramChannelConfig(),
    hasJoinedTelegram: Boolean = false,
    onTelegramOpened: (String) -> Unit = {},
    onOpenAdminTelegramSetup: (() -> Unit)? = null,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(MidnightBg, MidnightDeep))),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "License & APK Architecture",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )

            if (telegramConfig.hasConfiguredChannel() || isAdmin) {
                TelegramChannelCard(
                    config = telegramConfig,
                    hasJoined = hasJoinedTelegram,
                    isAdmin = isAdmin,
                    onChannelOpened = onTelegramOpened,
                    onConfigureInAdmin = if (isAdmin) onOpenAdminTelegramSetup else null,
                    compact = true
                )
            }

            // Active License Card
            Card(
                colors = CardDefaults.cardColors(containerColor = MidnightSurface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                        RoundedCornerShape(18.dp)
                    )
            ) {
                Column(
                    modifier = Modifier
                        .background(Brush.verticalGradient(listOf(MidnightSurfaceElevated, MidnightSurface)))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = if (activeLicense != null) "Active License" else "Admin Session",
                            style = MaterialTheme.typography.titleLarge
                        )
                    }

                    if (activeLicense != null) {
                        InfoLine("Key Code", activeLicense.keyCode)
                        InfoLine("Status", activeLicense.remainingDaysLabel())
                        InfoLine(
                            "Bound Devices",
                            "${activeLicense.boundDeviceIds.size} / ${activeLicense.maxDevices}"
                        )
                    }
                    InfoLine("Google Account", userEmail.ifBlank { "Signed in" })
                    InfoLine("This Device", deviceId)

                    OutlinedButton(
                        onClick = onSignOut,
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("license_sign_out_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Logout,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.sign_out))
                    }
                }
            }

            // Extension -> APK Guide (Bengali + English)
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MidnightSurface
                ),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        MidnightOutline.copy(alpha = 0.65f),
                        RoundedCornerShape(18.dp)
                    )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Code,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                        Text(
                            text = "Extension থেকে APK রূপান্তর গাইড",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    GuidePoint(
                        title = "1. chrome.tabs / chrome.scripting -> Android WebView",
                        detail = "ক্রোম এক্সটেনশনের background.js ও helpers.js সরাসরি APK-তে চলে না, তাই সেগুলোকে WebView + evaluateJavascript() দিয়ে নেটিভ Kotlin স্টেট-মেশিনে রূপান্তর করা হয়েছে।"
                    )
                    GuidePoint(
                        title = "2. chrome.cookies & browsingData -> CookieManager & WebStorage",
                        detail = "প্রতি সাইকেলের পর CookieManager.removeAllCookies() এবং WebStorage.deleteAllData() দিয়ে কুকিজ ও ক্যাশ পরিষ্কার করা হয়।"
                    )
                    GuidePoint(
                        title = "3. mail.js & XLSX -> OkHttp & ZipOutputStream",
                        detail = "TempMail Plus API থেকে OTP পোলিং এবং সেভ করা একাউন্ট Excel (.xlsx) ফাইলে এক্সপোর্ট সম্পূর্ণ অফলাইন-রেডি নেটিভ কোডে চলে।"
                    )
                }
            }

            // License Key Architecture Guide
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                ),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        RoundedCornerShape(18.dp)
                    )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "License Key সিস্টেম কীভাবে কাজ করে",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    GuidePoint(
                        title = "1. Admin Key Generator (Key Admin ট্যাব)",
                        detail = "অ্যাডমিন ইমেইল (rkantitalukder@gmail.com) দিয়ে সাইন-ইন করলে 7D / 30D / 90D / Lifetime কী তৈরি, কপি, ডিভাইস রিসেট এবং Revoke করা যায়।"
                    )
                    GuidePoint(
                        title = "2. Hardware Device Lock + Expiry",
                        detail = "ইউজার কী অ্যাক্টিভেট করলে Firebase Firestore-এ তার Google UID এবং এই ফোনের Device ID লক হয়ে যায়। মেয়াদ শেষ হলে বা Revoke করলে রানার সাথে সাথে বন্ধ হয়ে যায়।"
                    )
                    GuidePoint(
                        title = "3. Zero-Trust Firestore Security Rules",
                        detail = "কেউ অ্যাপ রিভার্স-ইঞ্জিনিয়ার করলেও নিজের থেকে নতুন কী তৈরি বা অন্যের কী চুরি করতে পারবে না — সব যাচাই সার্ভার-সাইড Firestore Rules দিয়ে সুরক্ষিত।"
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun GuidePoint(title: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
