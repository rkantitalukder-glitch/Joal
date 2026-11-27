package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PhonelinkErase
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Brush
import com.example.model.LicensePlan
import com.example.model.LicenseRecord
import com.example.model.TelegramChannelConfig
import com.example.model.UiState
import com.example.ui.components.AdminTelegramConfigCard
import com.example.ui.components.TelegramChannelCard
import com.example.ui.theme.MidnightBg
import com.example.ui.theme.MidnightDeep
import com.example.ui.theme.MidnightOutline
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.MidnightSurfaceElevated

private enum class AdminSection { KEYS, TELEGRAM }

@Composable
fun AdminKeysScreen(
    licensesState: UiState<List<LicenseRecord>>,
    isGenerating: Boolean,
    actionMessage: String?,
    telegramConfig: TelegramChannelConfig = TelegramChannelConfig(),
    isSavingTelegramConfig: Boolean = false,
    initialShowTelegramTab: Boolean = false,
    showBackNavigation: Boolean = false,
    onBack: () -> Unit = {},
    onUseKeyOnDevice: ((String) -> Unit)? = null,
    onGenerateKey: (LicensePlan, Int, String) -> Unit,
    onToggleRevoke: (LicenseRecord) -> Unit,
    onResetDevices: (String) -> Unit,
    onDeleteKey: (String) -> Unit,
    onSaveTelegramConfig: (String, String, String, Boolean) -> Unit = { _, _, _, _ -> },
    modifier: Modifier = Modifier
) {
    if (showBackNavigation) {
        BackHandler(onBack = onBack)
    }

    val clipboard = LocalClipboardManager.current
    var activeSection by remember(initialShowTelegramTab) {
        mutableStateOf(if (initialShowTelegramTab) AdminSection.TELEGRAM else AdminSection.KEYS)
    }
    var selectedPlan by remember { mutableStateOf(LicensePlan.THIRTY_DAYS) }
    var maxDevices by remember { mutableIntStateOf(1) }
    var noteText by remember { mutableStateOf("") }
    var pendingDeleteKey by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(MidnightBg, MidnightDeep))),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (showBackNavigation) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("admin_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Admin Console",
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Text(
                        text = "Manage license keys & official Telegram channel link",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = activeSection == AdminSection.KEYS,
                    onClick = { activeSection = AdminSection.KEYS },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.VpnKey,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("License Keys") },
                    modifier = Modifier
                        .heightIn(min = 42.dp)
                        .testTag("admin_section_keys")
                )
                FilterChip(
                    selected = activeSection == AdminSection.TELEGRAM,
                    onClick = { activeSection = AdminSection.TELEGRAM },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Campaign,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("Telegram Channel") },
                    modifier = Modifier
                        .heightIn(min = 42.dp)
                        .testTag("admin_section_telegram")
                )
            }

            if (activeSection == AdminSection.TELEGRAM) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (!actionMessage.isNullOrBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = actionMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    AdminTelegramConfigCard(
                        config = telegramConfig,
                        isSaving = isSavingTelegramConfig,
                        onSaveConfig = onSaveTelegramConfig
                    )

                    if (telegramConfig.hasConfiguredChannel()) {
                        Text(
                            text = "User Preview",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TelegramChannelCard(
                            config = telegramConfig,
                            hasJoined = false,
                            isAdmin = true,
                            onChannelOpened = {}
                        )
                    }
                }
            } else {
                // Generator Card
            Card(
                colors = CardDefaults.cardColors(containerColor = MidnightSurface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        MidnightOutline.copy(alpha = 0.75f),
                        RoundedCornerShape(18.dp)
                    )
            ) {
                Column(
                    modifier = Modifier
                        .background(Brush.verticalGradient(listOf(MidnightSurfaceElevated, MidnightSurface)))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Generate New Key",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LicensePlan.entries.forEach { plan ->
                            FilterChip(
                                selected = selectedPlan == plan,
                                onClick = { selectedPlan = plan },
                                label = { Text(plan.label) },
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("admin_plan_${plan.code.lowercase()}")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Max Devices: $maxDevices",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { if (maxDevices > 1) maxDevices -= 1 },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("admin_devices_minus")
                            ) {
                                Text("-")
                            }
                            OutlinedButton(
                                onClick = { if (maxDevices < 10) maxDevices += 1 },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("admin_devices_plus")
                            ) {
                                Text("+")
                            }
                        }
                    }

                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it.take(120) },
                        label = { Text("Customer / Batch Note (optional)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_note_input")
                    )

                    Button(
                        onClick = {
                            onGenerateKey(selectedPlan, maxDevices, noteText)
                            noteText = ""
                        },
                        enabled = !isGenerating,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("admin_generate_key_button")
                    ) {
                        if (isGenerating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Minting Key...")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Generate ${selectedPlan.code} Key",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }
            }

            if (!actionMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = actionMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // Keys List
            when (licensesState) {
                is UiState.Loading -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
                is UiState.Error -> {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = licensesState.message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
                is UiState.Success -> {
                    val keys = licensesState.data
                    if (keys.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No license keys generated yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(keys, key = { it.keyCode }) { item ->
                                LicenseKeyCard(
                                    record = item,
                                    onCopy = { clipboard.setText(AnnotatedString(item.keyCode)) },
                                    onUseOnDevice = onUseKeyOnDevice?.let { fn ->
                                        { fn(item.keyCode) }
                                    },
                                    onToggleRevoke = { onToggleRevoke(item) },
                                    onResetDevices = { onResetDevices(item.keyCode) },
                                    onDelete = { pendingDeleteKey = item.keyCode }
                                )
                            }
                        }
                    }
                }
            }
            }
        }
    }

    if (pendingDeleteKey != null) {
        val target = pendingDeleteKey!!
        AlertDialog(
            onDismissRequest = { pendingDeleteKey = null },
            title = { Text("Delete License Key?") },
            text = { Text("Permanently remove $target from Firestore?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteKey = null
                        onDeleteKey(target)
                    },
                    modifier = Modifier.testTag("confirm_delete_key_button")
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteKey = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun LicenseKeyCard(
    record: LicenseRecord,
    onCopy: () -> Unit,
    onUseOnDevice: (() -> Unit)?,
    onToggleRevoke: () -> Unit,
    onResetDevices: () -> Unit,
    onDelete: () -> Unit
) {
    val badgeColor = when (record.status) {
        "active" -> MaterialTheme.colorScheme.primaryContainer
        "revoked" -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    val badgeTextColor = when (record.status) {
        "active" -> MaterialTheme.colorScheme.onPrimaryContainer
        "revoked" -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                RoundedCornerShape(16.dp)
            )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VpnKey,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = record.keyCode,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
                Surface(
                    color = badgeColor,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = record.status.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeTextColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = "${record.plan} • ${record.remainingDaysLabel()} • Devices ${record.boundDeviceIds.size}/${record.maxDevices}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (record.ownerEmail.isNotBlank()) {
                Text(
                    text = "Owner: ${record.ownerEmail}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
            if (record.note.isNotBlank()) {
                Text(
                    text = "Note: ${record.note}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onCopy,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("copy_key_${record.keyCode}")
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy")
                }

                if (onUseOnDevice != null && record.status != "revoked") {
                    OutlinedButton(
                        onClick = onUseOnDevice,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("use_key_${record.keyCode}")
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Use Key")
                    }
                }

                if (record.boundDeviceIds.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onResetDevices,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("reset_devices_${record.keyCode}")
                    ) {
                        Icon(Icons.Rounded.PhonelinkErase, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reset Devices")
                    }
                }

                OutlinedButton(
                    onClick = onToggleRevoke,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("revoke_key_${record.keyCode}")
                ) {
                    Icon(Icons.Rounded.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (record.status == "revoked") "Restore" else "Revoke")
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_key_${record.keyCode}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = "Delete key ${record.keyCode}",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}
