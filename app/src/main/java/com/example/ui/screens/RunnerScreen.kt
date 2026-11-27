package com.example.ui.screens

import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.model.AutomationLogEntry
import com.example.model.AutomationStep
import com.example.model.Country2Fa
import com.example.model.TelegramChannelConfig
import com.example.ui.components.TelegramChannelCard
import com.example.ui.components.openTelegramChannel

@Composable
fun RunnerScreen(
    isRunning: Boolean,
    currentStep: AutomationStep,
    completedCount: Int,
    currentWebUrl: String,
    savedPassword: String,
    selectedCountry: Country2Fa,
    logs: List<AutomationLogEntry>,
    telegramConfig: TelegramChannelConfig = TelegramChannelConfig(),
    hasJoinedTelegram: Boolean = false,
    onTelegramOpened: (String) -> Unit = {},
    onAttachWebView: (WebView) -> Unit,
    onDetachWebView: (WebView) -> Unit,
    onPasswordChange: (String) -> Unit,
    onCountryChange: (Country2Fa) -> Unit,
    onStart: (String, Country2Fa) -> Unit,
    onStop: () -> Unit,
    onWipeSession: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val requiresTelegramJoin = telegramConfig.requireJoinBeforeRun &&
        telegramConfig.hasConfiguredChannel() &&
        !hasJoinedTelegram
    var mountedWebView by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            mountedWebView?.let { wv ->
                onDetachWebView(wv)
                wv.stopLoading()
                wv.destroy()
            }
            mountedWebView = null
        }
    }

    var passwordText by remember(savedPassword) { mutableStateOf(savedPassword) }
    var passwordVisible by remember { mutableStateOf(false) }
    var hudExpanded by remember { mutableStateOf(true) }
    var logsExpanded by remember { mutableStateOf(true) }
    var showCountryPicker by remember { mutableStateOf(false) }
    var countrySearch by remember { mutableStateOf("") }
    val logListState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            logListState.animateScrollToItem(logs.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Collapsible Command HUD (mirrors Chrome extension popup.js + overlay.js)
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
                ),
            shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isRunning) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentStep.label,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = currentWebUrl.ifBlank { "about:blank" },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (telegramConfig.hasConfiguredChannel()) {
                        IconButton(
                            onClick = {
                                openTelegramChannel(context, telegramConfig) { openedUrl ->
                                    onTelegramOpened(openedUrl)
                                }
                            },
                            modifier = Modifier.testTag("runner_telegram_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Join Telegram channel",
                                tint = Color(0xFF29B6F6)
                            )
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "Done: $completedCount",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    IconButton(
                        onClick = { hudExpanded = !hudExpanded },
                        modifier = Modifier.testTag("toggle_hud_button")
                    ) {
                        Icon(
                            imageVector = if (hudExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (hudExpanded) "Collapse controls" else "Expand controls"
                        )
                    }
                }

                if (requiresTelegramJoin) {
                    TelegramChannelCard(
                        config = telegramConfig,
                        hasJoined = false,
                        isAdmin = false,
                        onChannelOpened = onTelegramOpened,
                        compact = true
                    )
                }

                AnimatedVisibility(visible = hudExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = passwordText,
                            onValueChange = {
                                passwordText = it
                                onPasswordChange(it)
                            },
                            enabled = !isRunning,
                            label = { Text("Account Password (min 6 chars)") },
                            singleLine = true,
                            visualTransformation = if (passwordVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = { passwordVisible = !passwordVisible },
                                    modifier = Modifier.testTag("toggle_password_visibility")
                                ) {
                                    Icon(
                                        imageVector = if (passwordVisible) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = "Toggle password visibility"
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("runner_password_input")
                        )

                        val orderedCountries = remember(selectedCountry) {
                            listOf(selectedCountry) + Country2Fa.entries.filter { it != selectedCountry }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AssistChip(
                                onClick = {
                                    if (!isRunning) {
                                        countrySearch = ""
                                        showCountryPicker = true
                                    }
                                },
                                enabled = !isRunning,
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Public,
                                        contentDescription = "All countries",
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = { Text("All (${Country2Fa.entries.size})") },
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("open_country_picker_button")
                            )
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                orderedCountries.forEach { country ->
                                    FilterChip(
                                        selected = selectedCountry == country,
                                        onClick = { if (!isRunning) onCountryChange(country) },
                                        enabled = !isRunning,
                                        label = { Text("${country.code} ${country.dialCode}") },
                                        modifier = Modifier
                                            .heightIn(min = 40.dp)
                                            .testTag("country_chip_${country.code.lowercase()}")
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    if (isRunning) {
                                        onStop()
                                    } else if (requiresTelegramJoin) {
                                        openTelegramChannel(context, telegramConfig) { openedUrl ->
                                            onTelegramOpened(openedUrl)
                                        }
                                    } else {
                                        onStart(passwordText, selectedCountry)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isRunning) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    contentColor = if (isRunning) {
                                        MaterialTheme.colorScheme.onError
                                    } else {
                                        MaterialTheme.colorScheme.onPrimary
                                    }
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag(if (isRunning) "runner_stop_button" else "runner_start_button")
                            ) {
                                Icon(
                                    imageVector = when {
                                        isRunning -> Icons.Rounded.Stop
                                        requiresTelegramJoin -> Icons.AutoMirrored.Rounded.Send
                                        else -> Icons.Rounded.PlayArrow
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = when {
                                        isRunning -> stringResource(R.string.stop_task)
                                        requiresTelegramJoin -> "Join Telegram"
                                        else -> stringResource(R.string.start_task)
                                    },
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                )
                            }

                            OutlinedButton(
                                onClick = onWipeSession,
                                enabled = !isRunning,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("runner_wipe_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CleaningServices,
                                    contentDescription = "Wipe cookies and session",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Wipe")
                            }
                        }
                    }
                }
            }
        }

        // Embedded WebView Viewport
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(14.dp))
                .clipToBounds()
                .background(MaterialTheme.colorScheme.background)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(14.dp)
                )
        ) {
            AndroidView(
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        clipChildren = true
                        clipToPadding = true
                        clipToOutline = true
                        setBackgroundColor(AndroidColor.parseColor("#070D1A"))
                        val wv = WebView(ctx).apply {
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                        addView(wv)
                        mountedWebView = wv
                        onAttachWebView(wv)
                    }
                },
                onRelease = { container ->
                    val wv = (0 until container.childCount)
                        .map { container.getChildAt(it) }
                        .filterIsInstance<WebView>()
                        .firstOrNull()
                    if (wv != null) {
                        onDetachWebView(wv)
                        container.removeAllViews()
                        wv.stopLoading()
                        wv.destroy()
                    }
                    mountedWebView = null
                },
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            )
        }

        // Live Terminal Log Drawer
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Terminal,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "LIVE EXECUTION LOG (${logs.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    IconButton(
                        onClick = { logsExpanded = !logsExpanded },
                        modifier = Modifier.testTag("toggle_logs_button")
                    ) {
                        Icon(
                            imageVector = if (logsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (logsExpanded) "Hide logs" else "Show logs"
                        )
                    }
                }

                AnimatedVisibility(visible = logsExpanded) {
                    LazyColumn(
                        state = logListState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.background)
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        if (logs.isEmpty()) {
                            item {
                                Text(
                                    text = "Ready. Enter password, select 2FA country, and tap Start.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            items(logs, key = { it.id }) { log ->
                                Text(
                                    text = "[${log.timestamp}] ${log.message}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (log.isError) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onBackground
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCountryPicker) {
        val filteredCountries = remember(countrySearch) {
            val q = countrySearch.trim().lowercase()
            if (q.isBlank()) {
                Country2Fa.entries
            } else {
                Country2Fa.entries.filter {
                    it.displayName.lowercase().contains(q) ||
                        it.code.lowercase().contains(q) ||
                        it.dialCode.contains(q)
                }
            }
        }
        AlertDialog(
            onDismissRequest = { showCountryPicker = false },
            title = { Text("Select 2FA Country (${Country2Fa.entries.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = countrySearch,
                        onValueChange = { countrySearch = it },
                        singleLine = true,
                        leadingIcon = {
                            Icon(imageVector = Icons.Rounded.Search, contentDescription = null)
                        },
                        placeholder = { Text("Search country or code (+91, UK...)") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("country_search_input")
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filteredCountries, key = { it.code }) { country ->
                            val isSelected = country == selectedCountry
                            Surface(
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onCountryChange(country)
                                        showCountryPicker = false
                                    }
                                    .testTag("country_dialog_item_${country.code.lowercase()}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${country.displayName} (${country.code})",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        )
                                        Text(
                                            text = country.dialCode,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCountryPicker = false }) {
                    Text("Close")
                }
            }
        )
    }
}
