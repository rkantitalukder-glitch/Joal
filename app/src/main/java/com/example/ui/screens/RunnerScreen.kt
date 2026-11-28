package com.example.ui.screens

import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Splitscreen
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.model.AutomationMode
import com.example.model.Country2Fa
import com.example.model.RunnerTabUiState
import com.example.model.TelegramChannelConfig
import com.example.ui.components.TopTelegramChannelBar
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanBright
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanTertiary
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldOnContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.MidnightBg
import com.example.ui.theme.MidnightDeep
import com.example.ui.theme.MidnightOutline
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.MidnightSurfaceElevated
import com.example.ui.theme.MidnightSurfaceVariant
import kotlin.math.roundToInt

private fun Context.dpPx(dp: Float): Int =
    (dp * resources.displayMetrics.density).roundToInt()

private class TabWebContainer(
    context: Context,
    val tabIndex: Int
) : LinearLayout(context) {
    var allowUserTouch: Boolean = true
    var onSelectPane: (() -> Unit)? = null
    var onToggleRunPane: (() -> Unit)? = null
    var onWipePane: (() -> Unit)? = null
    var onToggleFocusPane: (() -> Unit)? = null

    val webSlot: FrameLayout
    private val statusDot: View
    private val titleView: TextView
    private val countPill: TextView
    private val toggleBtn: TextView
    private val wipeBtn: TextView
    private val focusBtn: TextView
    private val borderDrawable: GradientDrawable

    private val accentColor: Int = if (tabIndex == 0) {
        AndroidColor.parseColor("#10B981")
    } else {
        AndroidColor.parseColor("#22D3EE")
    }
    private val accentFillColor: Int = if (tabIndex == 0) {
        AndroidColor.parseColor("#143B2E")
    } else {
        AndroidColor.parseColor("#103242")
    }

    init {
        orientation = VERTICAL
        clipToOutline = true
        clipChildren = true
        clipToPadding = true

        borderDrawable = GradientDrawable().apply {
            setColor(AndroidColor.parseColor("#030711"))
            cornerRadius = context.dpPx(12f).toFloat()
            setStroke(context.dpPx(1.25f), AndroidColor.parseColor("#1F2B3E"))
        }
        background = borderDrawable

        val headerBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(AndroidColor.parseColor("#0D1526"))
            setPadding(context.dpPx(8f), context.dpPx(2f), context.dpPx(6f), context.dpPx(2f))
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dpPx(30f))
            setOnClickListener { onSelectPane?.invoke() }
        }

        statusDot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(AndroidColor.parseColor("#64748B"))
            }
            layoutParams = LayoutParams(context.dpPx(7f), context.dpPx(7f)).apply {
                marginEnd = context.dpPx(6f)
            }
        }

        titleView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(AndroidColor.parseColor("#E2E8F0"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "TAB ${tabIndex + 1} • Idle"
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dpPx(6f)
            }
        }

        countPill = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentColor)
            setPadding(context.dpPx(6f), context.dpPx(2f), context.dpPx(6f), context.dpPx(2f))
            background = GradientDrawable().apply {
                setColor(accentFillColor)
                cornerRadius = context.dpPx(6f).toFloat()
            }
            text = "0"
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = context.dpPx(5f)
            }
        }

        toggleBtn = createActionChip(context, "Run", accentFillColor, accentColor) {
            onSelectPane?.invoke()
            onToggleRunPane?.invoke()
        }
        wipeBtn = createActionChip(
            context,
            "Wipe",
            AndroidColor.parseColor("#162136"),
            AndroidColor.parseColor("#93C5FD")
        ) {
            onSelectPane?.invoke()
            onWipePane?.invoke()
        }
        focusBtn = createActionChip(
            context,
            "Zoom",
            AndroidColor.parseColor("#162136"),
            AndroidColor.parseColor("#CBD5E1")
        ) {
            onSelectPane?.invoke()
            onToggleFocusPane?.invoke()
        }

        headerBar.addView(statusDot)
        headerBar.addView(titleView)
        headerBar.addView(countPill)
        headerBar.addView(toggleBtn)
        headerBar.addView(wipeBtn)
        headerBar.addView(focusBtn)

        val divider = View(context).apply {
            setBackgroundColor(AndroidColor.parseColor("#1E293B"))
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dpPx(1f))
        }

        webSlot = FrameLayout(context).apply {
            setBackgroundColor(AndroidColor.parseColor("#030711"))
            clipChildren = true
            clipToPadding = true
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        addView(headerBar)
        addView(divider)
        addView(webSlot)
    }

    private fun createActionChip(
        context: Context,
        label: String,
        bgColor: Int,
        fgColor: Int,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(fgColor)
        setPadding(context.dpPx(7f), context.dpPx(3f), context.dpPx(7f), context.dpPx(3f))
        minWidth = context.dpPx(36f)
        background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = context.dpPx(6f).toFloat()
        }
        layoutParams = LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            marginStart = context.dpPx(4f)
        }
        setOnClickListener { onClick() }
    }

    fun bindState(
        tab: RunnerTabUiState,
        isSelected: Boolean,
        isSplitView: Boolean
    ) {
        val stepText = if (tab.isRunning) {
            if (tab.totalSteps > 0) "${tab.currentStep.label} (${tab.stepIndex}/${tab.totalSteps})" else tab.currentStep.label
        } else {
            "Idle"
        }
        val mailHint = tab.activeEmail.substringBefore("@").takeIf { tab.isRunning && it.isNotBlank() }
        titleView.text = if (mailHint != null) {
            "T${tabIndex + 1} • $stepText • $mailHint"
        } else {
            "T${tabIndex + 1} • $stepText"
        }
        countPill.text = "${tab.completedCount}"

        (statusDot.background as? GradientDrawable)?.setColor(
            when {
                tab.isRunning -> accentColor
                tab.lastError != null -> AndroidColor.parseColor("#F59E0B")
                else -> AndroidColor.parseColor("#64748B")
            }
        )

        val strokeColor = when {
            tab.isRunning && isSelected -> accentColor
            tab.isRunning -> ColorMix(accentColor, 0.72f)
            isSelected -> ColorMix(accentColor, 0.55f)
            else -> AndroidColor.parseColor("#1F2B3E")
        }
        borderDrawable.setStroke(
            context.dpPx(if (tab.isRunning || isSelected) 1.5f else 1f),
            strokeColor
        )

        toggleBtn.text = if (tab.isRunning) "Stop" else "Run"
        (toggleBtn.background as? GradientDrawable)?.setColor(
            if (tab.isRunning) AndroidColor.parseColor("#4C1D24") else accentFillColor
        )
        toggleBtn.setTextColor(
            if (tab.isRunning) AndroidColor.parseColor("#FCA5A5") else accentColor
        )

        wipeBtn.isEnabled = !tab.isRunning
        wipeBtn.alpha = if (tab.isRunning) 0.35f else 1f
        focusBtn.text = if (isSplitView) "Zoom" else "Split"
    }

    private fun ColorMix(color: Int, alphaFraction: Float): Int {
        val a = (255 * alphaFraction).roundToInt().coerceIn(0, 255)
        return AndroidColor.argb(a, AndroidColor.red(color), AndroidColor.green(color), AndroidColor.blue(color))
    }

    override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = !allowUserTouch
}

private class DualWebViewHost(
    val root: FrameLayout,
    val containers: List<TabWebContainer>,
    val webViews: MutableList<WebView?>,
    val epochs: MutableList<Int>,
    var isSplitView: Boolean = true,
    var safeIndex: Int = 0
)

private fun layoutDualContainers(
    host: DualWebViewHost,
    isSplitView: Boolean,
    safeIndex: Int
) {
    host.isSplitView = isSplitView
    host.safeIndex = safeIndex
    val w = host.root.width
    val h = host.root.height
    if (w <= 0 || h <= 0) return

    val density = host.root.resources.displayMetrics.density
    val gapPx = (6f * density).roundToInt()
    val wideThresholdPx = (600f * density).roundToInt()
    val landscapeMinPx = (500f * density).roundToInt()
    val isSideBySide = w >= wideThresholdPx || (w > h && w >= landscapeMinPx)

    if (isSplitView) {
        val first = host.containers.getOrNull(0) ?: return
        val second = host.containers.getOrNull(1) ?: return
        first.alpha = 1f
        second.alpha = 1f
        first.visibility = View.VISIBLE
        second.visibility = View.VISIBLE
        first.allowUserTouch = true
        second.allowUserTouch = true

        if (isSideBySide) {
            val leftW = ((w - gapPx) / 2).coerceAtLeast(1)
            val rightW = (w - leftW - gapPx).coerceAtLeast(1)
            applyBoundsIfChanged(first, leftW, h, 0, 0)
            applyBoundsIfChanged(second, rightW, h, leftW + gapPx, 0)
        } else {
            val topH = ((h - gapPx) / 2).coerceAtLeast(1)
            val bottomH = (h - topH - gapPx).coerceAtLeast(1)
            applyBoundsIfChanged(first, w, topH, 0, 0)
            applyBoundsIfChanged(second, w, bottomH, 0, topH + gapPx)
        }
    } else {
        host.containers.forEachIndexed { idx, container ->
            val isSelected = idx == safeIndex
            container.alpha = if (isSelected) 1f else 0f
            container.visibility = View.VISIBLE
            container.allowUserTouch = isSelected
            applyBoundsIfChanged(container, w, h, 0, 0)
        }
        host.containers.getOrNull(safeIndex)?.bringToFront()
    }
}

private fun applyBoundsIfChanged(
    view: View,
    targetW: Int,
    targetH: Int,
    targetLeft: Int,
    targetTop: Int
) {
    val lp = (view.layoutParams as? FrameLayout.LayoutParams)
        ?: FrameLayout.LayoutParams(targetW, targetH)
    if (lp.width != targetW ||
        lp.height != targetH ||
        lp.leftMargin != targetLeft ||
        lp.topMargin != targetTop
    ) {
        lp.width = targetW
        lp.height = targetH
        lp.leftMargin = targetLeft
        lp.topMargin = targetTop
        view.layoutParams = lp
    }
}

@Composable
fun RunnerScreen(
    tabStates: List<RunnerTabUiState>,
    activeTabIndex: Int,
    tabWebViewEpochs: List<Int>,
    savedPassword: String,
    selectedCountry: Country2Fa,
    selectedMode: AutomationMode = AutomationMode.MUSE_TO_META,
    telegramConfig: TelegramChannelConfig = TelegramChannelConfig(),
    hasJoinedTelegram: Boolean = false,
    onTelegramOpened: (String) -> Unit = {},
    onSelectTab: (Int) -> Unit,
    onAttachWebView: (Int, WebView) -> Unit,
    onDetachWebView: (Int, WebView) -> Unit,
    onPasswordChange: (String) -> Unit,
    onCountryChange: (Country2Fa) -> Unit,
    onModeChange: (AutomationMode) -> Unit = {},
    onStartTab: (Int, String, Country2Fa) -> Unit,
    onStopTab: (Int) -> Unit,
    onStartBoth: (String, Country2Fa) -> Unit,
    onStopAll: () -> Unit,
    onWipeTab: (Int) -> Unit,
    onClearTabLogs: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeIndex = activeTabIndex.coerceIn(0, (tabStates.size - 1).coerceAtLeast(0))
    val activeTab = tabStates.getOrNull(safeIndex) ?: RunnerTabUiState(tabIndex = 0, title = "Tab 1")
    val anyTabRunning = tabStates.any { it.isRunning }
    val bothTabsRunning = tabStates.size >= 2 && tabStates.all { it.isRunning }

    var hostHolder by remember { mutableStateOf<DualWebViewHost?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            hostHolder?.let { host ->
                host.webViews.forEachIndexed { idx, wv ->
                    if (wv != null) {
                        onDetachWebView(idx, wv)
                        wv.stopLoading()
                        wv.destroy()
                    }
                }
                host.webViews.replaceAll { null }
            }
            hostHolder = null
        }
    }

    var passwordText by remember(savedPassword) { mutableStateOf(savedPassword) }
    var passwordVisible by remember { mutableStateOf(false) }
    var isSplitView by remember { mutableStateOf(true) }
    var hudExpanded by remember { mutableStateOf(true) }
    var wasAnyRunning by remember { mutableStateOf(false) }
    var logsExpanded by remember { mutableStateOf(false) }
    var showCountryPicker by remember { mutableStateOf(false) }
    var countrySearch by remember { mutableStateOf("") }
    val logListState = rememberLazyListState()

    // Auto-fold settings HUD when automation starts so both Split WebViews get full workspace height
    LaunchedEffect(anyTabRunning) {
        if (anyTabRunning && !wasAnyRunning) {
            hudExpanded = false
        }
        wasAnyRunning = anyTabRunning
    }

    val pulseTransition = rememberInfiniteTransition(label = "runner_status_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.32f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 820),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    val activeLogs = activeTab.logs
    val lastLog = activeLogs.lastOrNull()
    LaunchedEffect(safeIndex, lastLog?.id, logsExpanded) {
        if (logsExpanded && activeLogs.isNotEmpty()) {
            logListState.scrollToItem(activeLogs.lastIndex)
        }
    }

    val tabAccent = if (safeIndex == 0) EmeraldPrimary else CyanTertiary
    val tabAccentBright = if (safeIndex == 0) EmeraldBright else CyanBright
    val tabContainerAccent = if (safeIndex == 0) EmeraldContainer else CyanContainer

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(MidnightBg, MidnightDeep)
                )
            )
    ) {
        if (telegramConfig.hasConfiguredChannel()) {
            TopTelegramChannelBar(
                config = telegramConfig,
                hasJoined = hasJoinedTelegram,
                onChannelOpened = onTelegramOpened,
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 2.dp)
            )
        }

        // Dual-Tab Status Dock + 2x Run / Stop All
        val dockShape = RoundedCornerShape(16.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 10.dp,
                    end = 10.dp,
                    top = if (telegramConfig.hasConfiguredChannel()) 2.dp else 6.dp,
                    bottom = 3.dp
                ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(dockShape)
                    .background(MidnightSurface)
                    .border(1.dp, MidnightOutline.copy(alpha = 0.65f), dockShape)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                tabStates.forEach { tab ->
                    val isSelected = tab.tabIndex == safeIndex
                    val accent = if (tab.tabIndex == 0) EmeraldPrimary else CyanTertiary
                    val accentBright = if (tab.tabIndex == 0) EmeraldBright else CyanBright
                    val borderColor by animateColorAsState(
                        targetValue = when {
                            isSelected -> accent.copy(alpha = 0.85f)
                            tab.isRunning -> accent.copy(alpha = 0.48f)
                            else -> Color.Transparent
                        },
                        animationSpec = tween(220),
                        label = "tab_border_${tab.tabIndex}"
                    )
                    val cardShape = RoundedCornerShape(12.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(cardShape)
                            .background(
                                if (isSelected) {
                                    Brush.verticalGradient(
                                        listOf(MidnightSurfaceElevated, MidnightSurfaceVariant.copy(alpha = 0.85f))
                                    )
                                } else {
                                    Brush.verticalGradient(
                                        listOf(MidnightDeep.copy(alpha = 0.65f), MidnightDeep.copy(alpha = 0.45f))
                                    )
                                }
                            )
                            .border(1.dp, borderColor, cardShape)
                            .clickable { onSelectTab(tab.tabIndex) }
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                            .testTag("runner_tab_${tab.tabIndex + 1}")
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .alpha(if (tab.isRunning) pulseAlpha else 1f)
                                            .clip(CircleShape)
                                            .background(
                                                when {
                                                    tab.isRunning -> accentBright
                                                    tab.lastError != null -> AmberSecondary
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                                }
                                            )
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = tab.title,
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp
                                            ),
                                            color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = when {
                                                tab.isRunning && tab.totalSteps > 0 ->
                                                    "${tab.stepIndex}/${tab.totalSteps} • ${tab.currentStep.label}"
                                                tab.isRunning -> tab.currentStep.label
                                                else -> "Idle"
                                            },
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                            color = if (tab.isRunning) accentBright else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Surface(
                                    color = accent.copy(alpha = if (isSelected) 0.22f else 0.12f),
                                    shape = RoundedCornerShape(7.dp)
                                ) {
                                    Text(
                                        text = "${tab.completedCount}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = accentBright,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }

                            if (tab.isRunning && tab.totalSteps > 0) {
                                LinearProgressIndicator(
                                    progress = { tab.progressFraction },
                                    color = accentBright,
                                    trackColor = MidnightOutline.copy(alpha = 0.45f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(2.5.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                )
                            }
                        }
                    }
                }
            }

            // 2x Run / Stop All quick batch button
            val batchShape = RoundedCornerShape(14.dp)
            Button(
                onClick = {
                    if (bothTabsRunning) {
                        onStopAll()
                    } else {
                        onStartBoth(passwordText, selectedCountry)
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (bothTabsRunning) CrimsonError else EmeraldPrimary,
                    contentColor = if (bothTabsRunning) Color.White else MaterialTheme.colorScheme.onPrimary
                ),
                shape = batchShape,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier
                    .heightIn(min = 56.dp)
                    .testTag(if (bothTabsRunning) "runner_stop_all_button" else "runner_start_both_button")
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = if (bothTabsRunning) Icons.Rounded.Stop else Icons.Rounded.Bolt,
                        contentDescription = if (bothTabsRunning) "Stop all tabs" else "Start both tabs",
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (bothTabsRunning) "Stop All" else "2x Run",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        )
                    )
                }
            }
        }

        // Collapsible Active Tab Command Center HUD + Split/Focus Toggle
        val hudShape = RoundedCornerShape(16.dp)
        Surface(
            color = Color.Transparent,
            shape = hudShape,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 2.dp)
                .clip(hudShape)
                .background(
                    Brush.verticalGradient(
                        listOf(MidnightSurfaceElevated, MidnightSurface)
                    )
                )
                .border(
                    width = 1.dp,
                    brush = if (activeTab.isRunning) {
                        Brush.horizontalGradient(
                            listOf(
                                tabAccent.copy(alpha = 0.78f),
                                tabAccentBright.copy(alpha = 0.45f)
                            )
                        )
                    } else {
                        Brush.horizontalGradient(
                            listOf(
                                MidnightOutline.copy(alpha = 0.85f),
                                MidnightOutline.copy(alpha = 0.5f)
                            )
                        )
                    },
                    shape = hudShape
                )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            color = tabContainerAccent.copy(alpha = 0.75f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.border(
                                1.dp,
                                tabAccent.copy(alpha = 0.45f),
                                RoundedCornerShape(8.dp)
                            )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                            ) {
                                if (activeTab.isIsolatedProfile) {
                                    Icon(
                                        imageVector = Icons.Rounded.Shield,
                                        contentDescription = "Isolated profile",
                                        tint = tabAccentBright,
                                        modifier = Modifier.size(11.dp)
                                    )
                                }
                                Text(
                                    text = "T${safeIndex + 1}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = tabAccentBright
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            val headerTitle = if (activeTab.isRunning && activeTab.totalSteps > 0) {
                                "${activeTab.currentStep.label} (${activeTab.stepIndex}/${activeTab.totalSteps})"
                            } else {
                                activeTab.currentStep.label
                            }
                            val headerSubtitle = when {
                                activeTab.isRunning && activeTab.activeEmail.isNotBlank() ->
                                    "${selectedMode.label} • ${activeTab.activeEmail}"
                                activeTab.currentWebUrl.isNotBlank() && activeTab.currentWebUrl != "about:blank" ->
                                    activeTab.currentWebUrl
                                else ->
                                    "${selectedMode.label} • ${selectedCountry.code} ${selectedCountry.dialCode}"
                            }
                            Text(
                                text = headerTitle,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = headerSubtitle,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        // Split View / Focus Mode toggle
                        Surface(
                            color = if (isSplitView) EmeraldContainer.copy(alpha = 0.65f) else CyanContainer.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(
                                    1.dp,
                                    if (isSplitView) EmeraldPrimary.copy(alpha = 0.45f) else CyanTertiary.copy(alpha = 0.45f),
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { isSplitView = !isSplitView }
                                .padding(horizontal = 8.dp)
                                .testTag("toggle_split_view_button")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (isSplitView) Icons.Rounded.Splitscreen else Icons.Rounded.Fullscreen,
                                    contentDescription = if (isSplitView) "Split screen active, tap for focus view" else "Focus view active, tap for split screen",
                                    tint = if (isSplitView) EmeraldBright else CyanBright,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (isSplitView) "Split" else "Focus",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (isSplitView) EmeraldBright else CyanBright
                                )
                            }
                        }

                        if (!hudExpanded) {
                            IconButton(
                                onClick = {
                                    if (activeTab.isRunning) {
                                        onStopTab(safeIndex)
                                    } else {
                                        onStartTab(safeIndex, passwordText, selectedCountry)
                                    }
                                },
                                modifier = Modifier.testTag("quick_toggle_tab_button")
                            ) {
                                Icon(
                                    imageVector = if (activeTab.isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                    contentDescription = if (activeTab.isRunning) "Stop active tab" else "Start active tab",
                                    tint = if (activeTab.isRunning) CrimsonError else tabAccentBright
                                )
                            }
                            IconButton(
                                onClick = { onWipeTab(safeIndex) },
                                enabled = !activeTab.isRunning,
                                modifier = Modifier.testTag("quick_wipe_tab_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CleaningServices,
                                    contentDescription = "Wipe active tab cookies",
                                    tint = if (!activeTab.isRunning) CyanTertiary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = { hudExpanded = !hudExpanded },
                            modifier = Modifier.testTag("toggle_hud_button")
                        ) {
                            Icon(
                                imageVector = if (hudExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (hudExpanded) "Collapse controls" else "Expand controls",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = hudExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AutomationMode.entries.forEach { mode ->
                                val isModeSelected = selectedMode == mode
                                val modeShape = RoundedCornerShape(12.dp)
                                Surface(
                                    color = if (isModeSelected) {
                                        tabContainerAccent.copy(alpha = 0.85f)
                                    } else {
                                        MidnightDeep.copy(alpha = 0.45f)
                                    },
                                    shape = modeShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clip(modeShape)
                                        .border(
                                            width = 1.dp,
                                            color = if (isModeSelected) {
                                                tabAccent.copy(alpha = 0.78f)
                                            } else {
                                                MidnightOutline.copy(alpha = 0.75f)
                                            },
                                            shape = modeShape
                                        )
                                        .clickable(enabled = !anyTabRunning) { onModeChange(mode) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                        .testTag("mode_chip_${mode.id}")
                                ) {
                                    Column(verticalArrangement = Arrangement.Center) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (isModeSelected) {
                                                            tabAccentBright
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                                        }
                                                    )
                                            )
                                            Text(
                                                text = mode.label,
                                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                                color = if (isModeSelected) {
                                                    tabAccentBright
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                maxLines = 1
                                            )
                                        }
                                        Text(
                                            text = mode.subtitle,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                            color = if (isModeSelected) {
                                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = passwordText,
                            onValueChange = {
                                passwordText = it
                                onPasswordChange(it)
                            },
                            enabled = !anyTabRunning,
                            label = {
                                Text(
                                    if (anyTabRunning) "Account Password (locked while running)"
                                    else "Account Password (min 6 chars)"
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = tabAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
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
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MidnightDeep.copy(alpha = 0.55f),
                                unfocusedContainerColor = MidnightDeep.copy(alpha = 0.35f),
                                focusedBorderColor = tabAccent,
                                unfocusedBorderColor = MidnightOutline
                            ),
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
                                    if (!anyTabRunning) {
                                        countrySearch = ""
                                        showCountryPicker = true
                                    }
                                },
                                enabled = !anyTabRunning,
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Public,
                                        contentDescription = "All countries",
                                        tint = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = { Text("All (${Country2Fa.entries.size})") },
                                shape = RoundedCornerShape(10.dp),
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = MidnightDeep.copy(alpha = 0.65f),
                                    labelColor = MaterialTheme.colorScheme.onSurface
                                ),
                                border = AssistChipDefaults.assistChipBorder(
                                    enabled = !anyTabRunning,
                                    borderColor = MidnightOutline
                                ),
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("open_country_picker_button")
                            )
                            LazyRow(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                items(orderedCountries, key = { it.code }) { country ->
                                    val selected = selectedCountry == country
                                    FilterChip(
                                        selected = selected,
                                        onClick = { if (!anyTabRunning) onCountryChange(country) },
                                        enabled = !anyTabRunning,
                                        label = {
                                            Text(
                                                text = "${country.code} ${country.dialCode}",
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                            )
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = tabContainerAccent,
                                            selectedLabelColor = tabAccentBright,
                                            containerColor = MidnightDeep.copy(alpha = 0.5f),
                                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = !anyTabRunning,
                                            selected = selected,
                                            borderColor = MidnightOutline,
                                            selectedBorderColor = tabAccent.copy(alpha = 0.7f)
                                        ),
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
                                    if (activeTab.isRunning) {
                                        onStopTab(safeIndex)
                                    } else {
                                        onStartTab(safeIndex, passwordText, selectedCountry)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (activeTab.isRunning) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        tabAccent
                                    },
                                    contentColor = if (activeTab.isRunning) {
                                        MaterialTheme.colorScheme.onError
                                    } else {
                                        MidnightDeep
                                    }
                                ),
                                shape = RoundedCornerShape(14.dp),
                                elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag(if (activeTab.isRunning) "runner_stop_button" else "runner_start_button")
                            ) {
                                Icon(
                                    imageVector = if (activeTab.isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (activeTab.isRunning) {
                                        "${stringResource(R.string.stop_task)} Tab ${safeIndex + 1}"
                                    } else {
                                        "${stringResource(R.string.start_task)} Tab ${safeIndex + 1}"
                                    },
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                                )
                            }

                            OutlinedButton(
                                onClick = { onWipeTab(safeIndex) },
                                enabled = !activeTab.isRunning,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = MidnightDeep.copy(alpha = 0.45f),
                                    contentColor = tabAccentBright
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("runner_wipe_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CleaningServices,
                                    contentDescription = "Wipe this tab cookies and session",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Wipe T${safeIndex + 1}",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Simultaneous Dual-WebView Viewport (both WebViews visible together in Split View, or zoomed in Focus Mode)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 3.dp)
                .clipToBounds()
        ) {
            AndroidView(
                factory = { ctx ->
                    val root = FrameLayout(ctx).apply {
                        clipChildren = true
                        clipToPadding = true
                        setBackgroundColor(AndroidColor.TRANSPARENT)
                    }
                    val containers = List(2) { idx ->
                        TabWebContainer(ctx, idx).apply {
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            visibility = View.VISIBLE
                        }
                    }
                    val webViews = MutableList<WebView?>(2) { null }
                    val epochs = MutableList(2) { idx -> tabWebViewEpochs.getOrElse(idx) { 0 } }
                    containers.forEachIndexed { idx, container ->
                        val wv = WebView(ctx).apply {
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                        container.webSlot.addView(wv)
                        root.addView(container)
                        webViews[idx] = wv
                        onAttachWebView(idx, wv)
                    }
                    val host = DualWebViewHost(
                        root = root,
                        containers = containers,
                        webViews = webViews,
                        epochs = epochs,
                        isSplitView = isSplitView,
                        safeIndex = safeIndex
                    )
                    root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                        root.post {
                            layoutDualContainers(host, host.isSplitView, host.safeIndex)
                        }
                    }
                    hostHolder = host
                    root
                },
                update = { _ ->
                    val host = hostHolder ?: return@AndroidView
                    for (idx in host.containers.indices) {
                        val container = host.containers[idx]
                        val targetEpoch = tabWebViewEpochs.getOrElse(idx) { 0 }
                        if (host.epochs[idx] != targetEpoch) {
                            host.epochs[idx] = targetEpoch
                            val oldWv = host.webViews[idx]
                            if (oldWv != null) {
                                onDetachWebView(idx, oldWv)
                                container.webSlot.removeAllViews()
                                oldWv.stopLoading()
                                oldWv.destroy()
                            }
                            val freshWv = WebView(host.root.context).apply {
                                layoutParams = FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            }
                            container.webSlot.addView(freshWv)
                            host.webViews[idx] = freshWv
                            onAttachWebView(idx, freshWv)
                        }

                        val tab = tabStates.getOrNull(idx)
                            ?: RunnerTabUiState(tabIndex = idx, title = "Tab ${idx + 1}")
                        container.onSelectPane = { onSelectTab(idx) }
                        container.onToggleRunPane = {
                            if (tab.isRunning) {
                                onStopTab(idx)
                            } else {
                                onStartTab(idx, passwordText, selectedCountry)
                            }
                        }
                        container.onWipePane = { onWipeTab(idx) }
                        container.onToggleFocusPane = {
                            if (isSplitView) {
                                onSelectTab(idx)
                                isSplitView = false
                            } else {
                                isSplitView = true
                            }
                        }
                        container.bindState(
                            tab = tab,
                            isSelected = idx == safeIndex,
                            isSplitView = isSplitView
                        )
                    }
                    layoutDualContainers(host, isSplitView, safeIndex)
                },
                onRelease = { _ ->
                    hostHolder?.let { host ->
                        host.webViews.forEachIndexed { idx, wv ->
                            if (wv != null) {
                                onDetachWebView(idx, wv)
                                host.containers[idx].webSlot.removeAllViews()
                                wv.stopLoading()
                                wv.destroy()
                            }
                        }
                        host.webViews.replaceAll { null }
                    }
                    hostHolder = null
                },
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            )
        }

        // Compact Per-Tab Live Terminal Log Drawer (shows latest line inline even when collapsed)
        Surface(
            color = MidnightSurface,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MidnightOutline.copy(alpha = 0.55f)
                )
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Terminal,
                                contentDescription = null,
                                tint = tabAccentBright,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "T${safeIndex + 1} LOG",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = tabAccentBright
                            )
                            Surface(
                                color = tabContainerAccent.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "${activeLogs.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tabAccentBright,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                            if (!logsExpanded && lastLog != null) {
                                Text(
                                    text = lastLog.message,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (lastLog.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (activeLogs.isNotEmpty()) {
                                IconButton(
                                    onClick = { onClearTabLogs(safeIndex) },
                                    modifier = Modifier.testTag("clear_logs_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteSweep,
                                        contentDescription = "Clear tab logs",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = { logsExpanded = !logsExpanded },
                                modifier = Modifier.testTag("toggle_logs_button")
                            ) {
                                Icon(
                                    imageVector = if (logsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = if (logsExpanded) "Hide logs" else "Show logs",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = logsExpanded) {
                        LazyColumn(
                            state = logListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(84.dp)
                                .padding(bottom = 5.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MidnightDeep)
                                .border(
                                    width = 1.dp,
                                    color = MidnightOutline.copy(alpha = 0.5f),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (activeLogs.isEmpty()) {
                                item {
                                    Text(
                                        text = "Tab ${safeIndex + 1} ready. Start this tab or tap 2x Run to watch both tabs live.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                items(activeLogs, key = { it.id }) { log ->
                                    val msgLower = log.message.lowercase()
                                    val logColor = when {
                                        log.isError -> MaterialTheme.colorScheme.error
                                        msgLower.contains("saved account") || msgLower.contains("completed") -> EmeraldBright
                                        msgLower.contains("cleared") -> CyanBright
                                        else -> MaterialTheme.colorScheme.onBackground
                                    }
                                    Text(
                                        text = "[${log.timestamp}] ${log.message}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = logColor
                                    )
                                }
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
            containerColor = MidnightSurface,
            title = { Text("Select 2FA Country (${Country2Fa.entries.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = countrySearch,
                        onValueChange = { countrySearch = it },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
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
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filteredCountries, key = { it.code }) { country ->
                            val isSelected = country == selectedCountry
                            Surface(
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MidnightSurfaceElevated
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(
                                        width = 1.dp,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                                        } else {
                                            MidnightOutline.copy(alpha = 0.45f)
                                        },
                                        shape = RoundedCornerShape(12.dp)
                                    )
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
