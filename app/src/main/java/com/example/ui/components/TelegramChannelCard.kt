package com.example.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.TelegramChannelConfig
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.MidnightSurfaceElevated
import com.example.ui.theme.TelegramDeep
import com.example.ui.theme.TelegramSky

fun openTelegramChannel(
    context: Context,
    config: TelegramChannelConfig,
    onOpened: (String) -> Unit = {}
): Boolean {
    val httpsUrl = config.normalizedJoinUrl()
    if (httpsUrl.isBlank()) return false

    val tgUri = config.telegramAppUri()
    val launchedApp = if (!tgUri.isNullOrBlank()) {
        try {
            val appIntent = Intent(Intent.ACTION_VIEW, Uri.parse(tgUri)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(appIntent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }
    } else {
        false
    }

    if (!launchedApp) {
        try {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(httpsUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(webIntent)
        } catch (_: Exception) {
            return false
        }
    }

    onOpened(httpsUrl)
    return true
}

@Composable
fun TopTelegramChannelBar(
    config: TelegramChannelConfig,
    hasJoined: Boolean,
    onChannelOpened: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val joinUrl = config.normalizedJoinUrl()
    if (joinUrl.isBlank()) return

    val barShape = RoundedCornerShape(14.dp)
    Surface(
        color = Color.Transparent,
        shape = barShape,
        modifier = modifier
            .fillMaxWidth()
            .clip(barShape)
            .background(
                Brush.horizontalGradient(
                    listOf(
                        TelegramDeep.copy(alpha = 0.24f),
                        MidnightSurfaceElevated,
                        MidnightSurface
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.horizontalGradient(
                    listOf(
                        TelegramSky.copy(alpha = 0.65f),
                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)
                    )
                ),
                shape = barShape
            )
            .clickable {
                openTelegramChannel(context, config) { openedUrl ->
                    onChannelOpened(openedUrl)
                }
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(TelegramSky, TelegramDeep))),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = config.channelTitle.ifBlank { "AutoTask Official Channel" },
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = joinUrl.removePrefix("https://"),
                    style = MaterialTheme.typography.labelSmall,
                    color = TelegramSky,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Button(
                onClick = {
                    openTelegramChannel(context, config) { openedUrl ->
                        onChannelOpened(openedUrl)
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (hasJoined) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        TelegramDeep
                    },
                    contentColor = if (hasJoined) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        Color.White
                    }
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier
                    .heightIn(min = 38.dp)
                    .testTag("runner_telegram_button")
            ) {
                Icon(
                    imageVector = if (hasJoined) {
                        Icons.Rounded.CheckCircle
                    } else {
                        Icons.AutoMirrored.Rounded.OpenInNew
                    },
                    contentDescription = null,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (hasJoined) "Channel" else "Join",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
            }
        }
    }
}

@Composable
fun TelegramChannelCard(
    config: TelegramChannelConfig,
    hasJoined: Boolean,
    isAdmin: Boolean,
    onChannelOpened: (String) -> Unit,
    onConfigureInAdmin: (() -> Unit)? = null,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val joinUrl = config.normalizedJoinUrl()
    var copiedLink by remember(joinUrl) { mutableStateOf(false) }

    if (joinUrl.isBlank() && !isAdmin) return

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                brush = Brush.horizontalGradient(
                    listOf(
                        TelegramSky.copy(alpha = 0.65f),
                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)
                    )
                ),
                shape = RoundedCornerShape(18.dp)
            )
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.verticalGradient(
                        listOf(MidnightSurfaceElevated, MidnightSurface)
                    )
                )
                .padding(if (compact) 12.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(if (compact) 36.dp else 42.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(listOf(TelegramSky, TelegramDeep))
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(if (compact) 18.dp else 20.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (joinUrl.isNotBlank()) {
                            config.channelTitle.ifBlank { "AutoTask Official Channel" }
                        } else {
                            "Telegram Channel Not Configured"
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (joinUrl.isNotBlank()) {
                            joinUrl.removePrefix("https://")
                        } else {
                            "Set your t.me channel link in Key Admin"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = TelegramSky,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (hasJoined && joinUrl.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Joined",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }

            if (joinUrl.isNotBlank()) {
                if (!compact && config.description.isNotBlank()) {
                    Text(
                        text = config.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            openTelegramChannel(context, config) { openedUrl ->
                                onChannelOpened(openedUrl)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (hasJoined) MaterialTheme.colorScheme.primary else TelegramDeep,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("join_telegram_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (hasJoined) "Open Telegram Channel" else "Join Telegram Channel",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    }

                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(joinUrl))
                            copiedLink = true
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                                RoundedCornerShape(12.dp)
                            )
                            .testTag("copy_telegram_link_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy Telegram channel link",
                            tint = if (copiedLink) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (isAdmin && onConfigureInAdmin != null) {
                OutlinedButton(
                    onClick = onConfigureInAdmin,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("configure_telegram_admin_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AdminPanelSettings,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Configure Channel in Key Admin")
                }
            }
        }
    }
}

@Composable
fun AdminTelegramConfigCard(
    config: TelegramChannelConfig,
    isSaving: Boolean,
    onSaveConfig: (title: String, rawUrl: String, description: String, requireJoinBeforeRun: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var titleInput by remember(config.channelTitle) { mutableStateOf(config.channelTitle) }
    var urlInput by remember(config.channelUrl) { mutableStateOf(config.channelUrl) }
    var descInput by remember(config.description) { mutableStateOf(config.description) }
    var requireJoin by remember(config.requireJoinBeforeRun) { mutableStateOf(config.requireJoinBeforeRun) }

    val previewConfig = remember(titleInput, urlInput, descInput, requireJoin) {
        TelegramChannelConfig(
            channelTitle = titleInput,
            channelUrl = urlInput,
            description = descInput,
            requireJoinBeforeRun = requireJoin
        )
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(
                1.dp,
                TelegramSky.copy(alpha = 0.5f),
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
                    imageVector = Icons.Rounded.Campaign,
                    contentDescription = null,
                    tint = TelegramSky
                )
                Column {
                    Text(
                        text = "Telegram Channel Setup",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Users see the Join banner at the top of Runner, License Gate & License.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            OutlinedTextField(
                value = titleInput,
                onValueChange = { titleInput = it.take(80) },
                label = { Text("Channel Title") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_tg_title_input")
            )

            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it.take(200) },
                label = { Text("Telegram Link or @username") },
                placeholder = { Text("https://t.me/your_channel or @your_channel") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_tg_url_input")
            )

            OutlinedTextField(
                value = descInput,
                onValueChange = { descInput = it.take(240) },
                label = { Text("Channel Description") },
                maxLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_tg_desc_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Highlight Top Join Banner",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = "Emphasize the top channel join banner without blocking Start",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = requireJoin,
                    onCheckedChange = { requireJoin = it },
                    modifier = Modifier.testTag("admin_tg_require_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onSaveConfig(titleInput, urlInput, descInput, requireJoin) },
                    enabled = !isSaving,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("admin_tg_save_button")
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Saving...")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Save,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save Telegram")
                    }
                }

                if (previewConfig.hasConfiguredChannel()) {
                    OutlinedButton(
                        onClick = { openTelegramChannel(context, previewConfig) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("admin_tg_test_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Test Telegram link",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Test")
                    }
                }
            }
        }
    }
}
