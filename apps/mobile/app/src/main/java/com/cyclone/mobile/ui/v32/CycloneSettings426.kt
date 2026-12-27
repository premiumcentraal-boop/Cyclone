package com.cyclone.mobile.ui.v32

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.heading
import com.cyclone.mobile.ui.v32.ask.AskRoundChip
import com.kyant.capsule.ContinuousCapsule
import com.cyclone.mobile.ui.v32.ask.AskGlass
import com.cyclone.mobile.ui.CycloneIcons
import com.kyant.capsule.ContinuousRoundedRectangle
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import com.cyclone.mobile.CycloneRelease
import com.cyclone.mobile.ai.CycloneAiAccessProfile
import com.cyclone.mobile.ai.CycloneAiAccessProfileStore
import com.cyclone.mobile.gateway.GatewaySettingsActivity
import com.cyclone.mobile.permissions.CyclonePermissionSetup
import com.cyclone.mobile.permissions.PhoneControlSnapshot
import com.cyclone.mobile.runtime.background.BackgroundSetup
import com.cyclone.mobile.runtime.background.BackgroundSetupActivity
import com.cyclone.mobile.secrets.VaultSettingsPanel
import com.cyclone.mobile.ui.overlay.WorkingIndicatorSettings
import com.cyclone.mobile.ui.RootFeaturesCard

private data class Settings426Row(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val value: String? = null,
    /** Plan 30: the setup card the ⓘ button shows again. */
    val info: com.cyclone.mobile.setup.SetupCard? = null,
)

private val settingsAutonomyProfiles = listOf(
    CycloneAiAccessProfile.GUIDED,
    CycloneAiAccessProfile.BALANCED,
    CycloneAiAccessProfile.FULL,
)

private fun settingsAutonomyLabel(profile: CycloneAiAccessProfile): String = when (profile) {
    CycloneAiAccessProfile.GUIDED -> "Ask often"
    CycloneAiAccessProfile.BALANCED -> "Balanced"
    CycloneAiAccessProfile.FULL -> "Independent"
}

@Composable
internal fun CycloneSettingsPage426(
    context: Context,
    refreshTick: Int,
    refresh: () -> Unit,
    section: String,
    onSetup: (com.cyclone.mobile.setup.SetupCard?) -> Unit = {},
    onSection: (String) -> Unit,
) {
    val activeSection = if (section == "Default intelligence") "Model & API" else section
    val prefs = context.getSharedPreferences(V39AiChatContract.PREFS, Context.MODE_PRIVATE)
    com.cyclone.mobile.brain.UserMdRuntime.initialize(context)
    var selectedModel by rememberSaveable(refreshTick) {
        mutableStateOf(com.cyclone.mobile.ai.OpenRouterCatalogStore.activeId(context))
    }
    var reasoningEffort by rememberSaveable(refreshTick) {
        mutableStateOf(prefs.getString("openrouter_reasoning_effort", "medium") ?: "medium")
    }
    var accessProfile by rememberSaveable(refreshTick) { mutableStateOf(CycloneAiAccessProfileStore.read(context)) }
    val phoneControl = CyclonePermissionSetup.phoneControlSnapshot(context)
    val notificationAccess = CyclonePermissionSetup.notificationAccessEnabled(context)
    val resultNotifications = CyclonePermissionSetup.resultNotificationsEnabled(context)
    val batteryUnrestricted = CyclonePermissionSetup.batteryUnrestricted(context)
    val background = remember(refreshTick) { BackgroundSetup.read(context) }
    val essentialsReady = listOf(phoneControl.ready, notificationAccess, resultNotifications, batteryUnrestricted).count { it }
    val setupCards = remember { com.cyclone.mobile.setup.SetupState.cards(context) }
    val setupDone = remember(refreshTick) { com.cyclone.mobile.setup.SetupState.done(context).size }
    LaunchedEffect(context) { com.cyclone.mobile.ui.v32.ask.VisualQuality.load(context) }
    val look = com.cyclone.mobile.ui.overlay.rememberLook(context)

    fun modelValue(): String = V39AiChatContract.modelForStored(selectedModel).label
    fun phoneValue(): String = when {
        phoneControl.ready -> "Ready"
        phoneControl.needsRepair -> "Repair"
        else -> "Setup"
    }
    fun workingIndicatorValue(): String {
        val mode = com.cyclone.mobile.ui.overlay.tracefield.TraceFieldPrefs.mode(context)
        return when (mode) {
            com.cyclone.mobile.ui.overlay.tracefield.TraceFieldMode.OFF -> "Off"
            com.cyclone.mobile.ui.overlay.tracefield.TraceFieldMode.EDGE -> "Edge only"
            com.cyclone.mobile.ui.overlay.tracefield.TraceFieldMode.FIELD ->
                com.cyclone.mobile.ui.overlay.tracefield.TraceFieldPrefs.style(context).label
        }
    }
    fun backgroundValue(): String = if (background.setupFailure == null) "Ready" else "Setup"

    if (activeSection.isEmpty()) {
        Settings426Root(
            phoneAttention = phoneControl.takeUnless { it.ready },
            setupProgress = (setupDone to setupCards.size).takeIf { setupDone < setupCards.size },
            groups = listOf(
                "Intelligence" to listOf(
                    Settings426Row("Model & API", "Model & API", CycloneIcons.Psychology, modelValue()),
                    Settings426Row("Phone autonomy", "Phone autonomy", CycloneIcons.PhoneAndroid, settingsAutonomyLabel(accessProfile)),
                    Settings426Row("User notes", "User notes", CycloneIcons.Person, if (com.cyclone.mobile.brain.UserMdRuntime.enabled) "On" else "Off"),
                ),
                // The two ways to reach Cyclone from outside the app stand together, near the top.
                "Reach Cyclone" to listOf(
                    Settings426Row("Assistant button", "Assistant button", CycloneIcons.TouchApp,
                        com.cyclone.mobile.ui.overlay.AssistChoice.label(context), com.cyclone.mobile.setup.SetupCard.ASSISTANT_SHORTCUT.takeIf { it in setupCards }),
                    Settings426Row("PC Gateway", "PC link", CycloneIcons.Computer,
                        com.cyclone.mobile.link.PhoneLinkRuntime.label(context)),
                ),
                "Voice" to listOf(
                    Settings426Row("Live voice", "Live voice", CycloneIcons.GraphicEq,
                        if (com.cyclone.mobile.voice.DriverMode.enabled(context)) "On" else "Off", com.cyclone.mobile.setup.SetupCard.DRIVER),
                    Settings426Row("Voice", "Voice", CycloneIcons.RecordVoiceOver, "OpenRouter"),
                ),
                "Phone" to listOf(
                    Settings426Row("Quick setup", "Quick setup", CycloneIcons.Bolt, "With root"),
                    Settings426Row("Phone control", "Phone control", CycloneIcons.Smartphone, phoneValue(), com.cyclone.mobile.setup.SetupCard.PHONE_CONTROL),
                    Settings426Row("Notifications", "Notifications", CycloneIcons.Notifications, if (resultNotifications) "On" else "Off", com.cyclone.mobile.setup.SetupCard.RESULTS),
                    Settings426Row("Background work", "Background work", CycloneIcons.CloudQueue, backgroundValue(),
                        com.cyclone.mobile.setup.SetupCard.BACKGROUND.takeIf { it in setupCards }),
                    Settings426Row("Permissions", "Permissions", CycloneIcons.Security, "$essentialsReady of 4"),
                ),
                "Look" to listOf(
                    Settings426Row(VISUAL_QUALITY, VISUAL_QUALITY, CycloneIcons.AutoAwesome, look.label),
                    Settings426Row("Working indicator", "Working indicator", CycloneIcons.Tune, workingIndicatorValue()),
                ),
                "Your data" to listOf(
                    Settings426Row("Profile engine", "Profiles", CycloneIcons.Layers, "Manage"),
                    // Plan 59: every account this phone keeps, with the profile it belongs to.
                    Settings426Row("Accounts", "Accounts", CycloneIcons.Person, "Saved"),
                    Settings426Row("App Maps", "App Maps", CycloneIcons.Layers, "On device"),
                    Settings426Row("Vault", "Vault", CycloneIcons.Key, "Slots only"),
                    Settings426Row("Storage", "Storage", CycloneIcons.Storage, "On device"),
                ),
                "Connections" to listOf(
                    Settings426Row("Connectors", "Connectors", CycloneIcons.Layers,
                        com.cyclone.mobile.connector.ConnectorRuntime.approvals(context).size.let { if (it == 0) "None" else "$it on" }),
                ),
                "Privacy & safety" to listOf(
                    Settings426Row("Privacy & safety", "Privacy & safety", CycloneIcons.Security),
                ),
                "About" to listOf(
                    Settings426Row("About", "About", CycloneIcons.Info, CycloneRelease.label),
                ),
            ),
            onOpen = { id ->
                when (id) {
                    SET_UP_CYCLONE -> onSetup(null)
                    "PC Gateway" -> open426(context, Intent(context, GatewaySettingsActivity::class.java))
                    else -> onSection(id)
                }
            },
            onInfo = onSetup,
        )
        return
    }

    LazyColumn(
        state = remember(activeSection) { LazyListState() },
        contentPadding = cyclonePageInsets(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        if (activeSection !in setOf("App Maps", "Vault")) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Settings426Title(if (activeSection == "Profile engine") "Profiles" else activeSection)
                    Settings426DetailSubtitle(activeSection)?.let { subtitle ->
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        when (activeSection) {
            "Working indicator" -> item {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    WorkingIndicatorSettings(context, showBackgroundCheck = true)
                }
            }

            VISUAL_QUALITY -> item {
                Column(verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    com.cyclone.mobile.ui.overlay.LookSetting(context)
                    Settings426Footer("When the phone gets hot, Cyclone uses fewer effects until it has cooled down. Over other apps, Premium bends a small picture of that app: kept only in memory, never saved. Apps that block screenshots get frosted glass.")
                }
            }

            "Assistant button" -> item { AssistantButton426(context) }
            "Live voice" -> item { DriverModeSettings(context, refresh, openVoice = { onSection("Voice") }) }
            "Voice" -> item { Settings426Surface { VoiceSettings(context) } }
            "Quick setup" -> item { CycloneQuickSetup(context, refresh) { onSection("Permissions") } }
            "Model & API" -> item {
                ModelApi426Card(
                    context = context,
                    modelId = selectedModel,
                    effort = reasoningEffort,
                    onChanged = { model, effort ->
                        selectedModel = model
                        reasoningEffort = effort
                        prefs.edit()
                            .putString(V39AiChatContract.MODEL_KEY, model)
                            .putString("openrouter_reasoning_effort", effort)
                            .apply()
                        refresh()
                    },
                )
            }

            "Phone autonomy" -> item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    V5SettingsGroup {
                        Column(Modifier.fillMaxWidth().selectableGroup()) {
                            settingsAutonomyProfiles.forEachIndexed { index, profile ->
                                val current = profile == accessProfile
                                Row(
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)
                                        .selectable(current, role = Role.RadioButton, onClick = {
                                            accessProfile = profile
                                            CycloneAiAccessProfileStore.write(context, profile)
                                            refresh()
                                        }).padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    val icon = when (profile) {
                                        CycloneAiAccessProfile.GUIDED -> CycloneIcons.Security
                                        CycloneAiAccessProfile.BALANCED -> CycloneIcons.Tune
                                        CycloneAiAccessProfile.FULL -> CycloneIcons.Bolt
                                    }
                                    CycloneMatrixIconTile(size = 36.dp) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(icon, null, Modifier.size(20.dp), tint = AskGlass.Ink)
                                        }
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(settingsAutonomyLabel(profile), style = MaterialTheme.typography.titleSmall)
                                        if (profile == CycloneAiAccessProfile.FULL) {
                                            Text("Recommended", style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Text(
                                            when (profile) {
                                                CycloneAiAccessProfile.GUIDED -> "Looks and reads. Asks before tapping or typing."
                                                CycloneAiAccessProfile.BALANCED -> "Taps and types. Asks before sharing."
                                                CycloneAiAccessProfile.FULL -> "Handles routine taps, typing and sharing."
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (current) Icon(CycloneIcons.Check, null, Modifier.size(20.dp))
                                }
                                if (index != settingsAutonomyProfiles.lastIndex) {
                                    CycloneHairline(Modifier.padding(start = 64.dp, end = 16.dp))
                                }
                            }
                        }
                    }
                    Settings426Surface {
                        Settings426InfoRow(
                            CycloneIcons.Security,
                            "Always asks first",
                            "Payments, passwords, permissions, deleting and final sends still require confirmation.",
                        )
                    }
                }
            }

            "User notes" -> item { UserNotes426Card(context, refresh) }

            "Phone control" -> {
                item {
                    V5PhoneControlCard(
                        snapshot = phoneControl,
                        onOpen = { open426(context, CyclonePermissionSetup.accessibilitySettings()) },
                        action = "Open Android Accessibility",
                    )
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Optional", modifier = Modifier.padding(start = 4.dp),
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        V5SettingsGroup {
                            Column {
                                CyclonePermissionRow(
                                    CycloneIcons.Notifications,
                                    "Notification triggers",
                                    "React to selected app notifications.",
                                    notificationAccess,
                                    if (notificationAccess) "Manage" else "Enable",
                                ) { open426(context, CyclonePermissionSetup.notificationAccessSettings()) }
                                CycloneHairline(Modifier.padding(start = 44.dp))
                                CyclonePermissionRow(
                                    CycloneIcons.BatteryChargingFull,
                                    "Unrestricted battery",
                                    "Keep scheduled work reliable while the phone is idle.",
                                    batteryUnrestricted,
                                    if (batteryUnrestricted) "Manage" else "Allow",
                                ) { open426(context, if (batteryUnrestricted) CyclonePermissionSetup.batteryOptimizationSettings() else CyclonePermissionSetup.batteryExemptionRequest(context)) }
                            }
                        }
                    }
                }
            }

            "Notifications" -> item {
                Settings426Surface {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CyclonePermissionRow(
                            CycloneIcons.Notifications,
                            "Notification triggers",
                            "Let routines react to selected app notifications.",
                            notificationAccess,
                            if (notificationAccess) "Manage" else "Enable",
                        ) { open426(context, CyclonePermissionSetup.notificationAccessSettings()) }
                        CyclonePermissionRow(
                            CycloneIcons.CheckCircle,
                            "Task results",
                            "Show a concise result after a task or routine.",
                            resultNotifications,
                            if (resultNotifications) "Manage" else "Allow",
                        ) {
                            if (!resultNotifications && Build.VERSION.SDK_INT >= 33) {
                                (context as? Activity)?.let { ActivityCompat.requestPermissions(it, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 320) }
                            } else open426(context, CyclonePermissionSetup.appDetails(context))
                        }
                    }
                }
            }

            "Background work" -> item {
                Settings426Surface(focus = true) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Settings426Readiness(
                            title = if (background.setupFailure == null) "Ready" else "Needs setup",
                            body = if (background.setupFailure == null) "Cyclone can keep a task running while you use your phone." else "Open setup to check the secure workspace requirements.",
                            ready = background.setupFailure == null,
                        )
                        CycloneLiquidTextAction(
                            label = if (background.setupFailure == null) "Review background setup" else "Set up background work",
                            onClick = { open426(context, Intent(context, BackgroundSetupActivity::class.java)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            "Permissions" -> item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Permissions426Card(context)
                    Codes426Card(context)
                }
            }
            "Profile engine" -> item { Settings426Surface { RootFeaturesCard() } }
            "App Maps" -> item { Settings426Surface { AppMapsSettingsSection(context, refreshTick) } }
            "Vault" -> item { Settings426Surface { VaultSettingsPanel() } }
            "Accounts" -> item { Settings426Surface { AccountsSettingsPanel() } }
            "Storage" -> item {
                Settings426Surface {
                    Settings426InfoRow(
                        CycloneIcons.Memory,
                        "Stored on this phone",
                        "Routines live in Skills. Learned app knowledge lives in Brain. Both stay on this phone.",
                    )
                }
            }
            "PC Gateway" -> item {
                LaunchedEffect(Unit) {
                    onSection("")
                    open426(context, Intent(context, GatewaySettingsActivity::class.java))
                }
            }
            "Connectors" -> item { Connectors426Card(context) }
            "Privacy & safety" -> {
                item {
                    V5SettingsGroup {
                        Settings426ActionRow(CycloneIcons.Lock, "Cyclone Safe", "Your protected space and recovery") {
                            context.startActivity(Intent(context, com.cyclone.mobile.runtime.safe.SafeActivity::class.java))
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Settings426Heading("Always on")
                        V5SettingsGroup {
                            Column {
                                Settings426ActionRow(CycloneIcons.Security, "One set of rules", "AI, routines and PC follow the same rules.")
                                CycloneHairline(Modifier.padding(start = 62.dp))
                                Settings426ActionRow(CycloneIcons.Visibility, "Checked results", "Cyclone checks what changed before calling a task done.")
                                CycloneHairline(Modifier.padding(start = 62.dp))
                                Settings426ActionRow(CycloneIcons.Key, "Secrets stay out", "Learning reports exclude passwords, one-time codes, tokens and typed values.")
                            }
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        V5SettingsGroup {
                            Settings426ActionRow(CycloneIcons.DeleteOutline, "Delete data", danger = true) {
                                context.startActivity(Intent(context, com.cyclone.mobile.ui.settings.DeleteAllDataScreen::class.java))
                            }
                        }
                        Settings426Footer("You see what will be removed before you confirm.")
                    }
                }
            }
            "About" -> item {
                Settings426Surface {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CycloneOrbitMark(Modifier.size(42.dp))
                            Text("Cyclone", style = MaterialTheme.typography.titleLarge)
                        }
                        CycloneHairline()
                        Settings426InfoRow(CycloneIcons.Info, "Version", CycloneRelease.version)
                        Settings426InfoRow(CycloneIcons.Smartphone, "Package", context.packageName)
                    }
                }
            }
        }
    }
}

private const val SET_UP_CYCLONE = "Set up Cyclone"
private const val VISUAL_QUALITY = "Visual quality"

/** R5: each Settings group has its own tile colour on the rain, so a group is found by colour before words. */
internal fun settingsGroupTile(group: String): Color = when (group) {
    "Intelligence" -> Color(0xFF7B61FF)
    "Voice" -> Color(0xFF30B85A)
    "Look" -> Color(0xFF3E7BFA)
    "Reach Cyclone" -> Color(0xFF64D2FF)
    "Phone" -> Color(0xFFFF9F0A)
    "Your data" -> Color(0xFF5E5CE6)
    "Connections" -> Color(0xFF64D2FF)
    "Privacy & safety" -> Color(0xFF0A84FF)
    else -> Color(0xFF8E8E93)
}

@Composable
private fun Settings426Root(
    phoneAttention: PhoneControlSnapshot?,
    setupProgress: Pair<Int, Int>?,
    groups: List<Pair<String, List<Settings426Row>>>,
    onOpen: (String) -> Unit,
    onInfo: (com.cyclone.mobile.setup.SetupCard) -> Unit,
) {
    LazyColumn(
        contentPadding = cyclonePageInsets(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item(key = "settings-title") { Settings426Title("Settings") }
        phoneAttention?.let { attention ->
            item(key = "phone-control-attention") {
                V5PhoneControlCard(
                    snapshot = attention,
                    onOpen = { onOpen("Phone control") },
                    action = HomePhoneControlCopy.action(attention) ?: "Phone control",
                )
            }
        }
        if (phoneAttention == null) {
            setupProgress?.let { (completed, total) ->
                item(key = "setup-progress") {
                    V5SettingsGroup(focus = true) {
                        Settings426ListRow(
                            Settings426Row(SET_UP_CYCLONE, "Set up Cyclone", CycloneIcons.CheckCircle, "$completed of $total"),
                            settingsGroupTile("Phone"),
                            onClick = { onOpen(SET_UP_CYCLONE) },
                            onInfo = onInfo,
                        )
                    }
                }
            }
        }
        groups.forEach { (groupTitle, rows) ->
            item(key = groupTitle) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (groupTitle !in setOf("About", "Privacy & safety")) Settings426Heading(groupTitle)
                    V5SettingsGroup {
                        Column {
                            val visibleRows = buildList {
                                addAll(rows.filterNot { phoneAttention != null && it.id == "Phone control" })
                                if (groupTitle == "Phone" && phoneAttention != null && setupProgress != null) {
                                    val (completed, total) = setupProgress
                                    add(Settings426Row(SET_UP_CYCLONE, SET_UP_CYCLONE, CycloneIcons.CheckCircle, "$completed of $total"))
                                }
                            }
                            visibleRows.forEachIndexed { index, row ->
                                Settings426ListRow(row, settingsGroupTile(groupTitle), onClick = { onOpen(row.id) }, onInfo = onInfo)
                                if (index != visibleRows.lastIndex) {
                                    CycloneHairline(Modifier.padding(start = 58.dp, end = 14.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun V5PhoneControlCard(snapshot: PhoneControlSnapshot, onOpen: () -> Unit, action: String) {
    V5SettingsGroup(focus = true) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(
                if (snapshot.ready) "Phone control" else "Needs attention",
                style = MaterialTheme.typography.labelMedium,
                color = AskGlass.Muted,
            )
            Text(
                if (snapshot.ready) "Ready" else "Phone control is unavailable",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(HomePhoneControlCopy.explanation(snapshot), style = MaterialTheme.typography.bodyMedium, color = AskGlass.Muted)
            CycloneLiquidTextAction(action, onClick = onOpen, prominent = true, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Settings426ListRow(row: Settings426Row, tile: Color, onClick: () -> Unit, onInfo: (com.cyclone.mobile.setup.SetupCard) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CycloneMatrixIconTile(size = 36.dp, fill = tile.copy(alpha = .37f)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(row.icon, null, Modifier.size(19.dp), tint = AskGlass.Ink)
            }
        }
        Text(row.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        row.value?.let {
            Text(
                it,
                modifier = Modifier.widthIn(max = 112.dp),
                style = MaterialTheme.typography.bodySmall,
                color = AskGlass.Muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        row.info?.let { card ->
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { onInfo(card) }
                    .semantics { contentDescription = "What is ${row.title}?" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(CycloneIcons.Info, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(CycloneIcons.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .65f))
    }
}

@Composable
private fun ModelApi426Card(
    context: Context,
    modelId: String,
    effort: String,
    onChanged: (String, String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Settings426Surface(focus = true) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Settings426Heading("Cyclone uses")
                CycloneModelIntelligencePanel(modelId, effort, readableSettingsNames = true, onChange = onChanged)
            }
        }
        CycloneOpenRouterCatalog(context, apiControlsAfterModels = true) {
            val active = com.cyclone.mobile.ai.OpenRouterCatalogStore.activeId(context)
            val savedEffort = com.cyclone.mobile.ai.OpenRouterCatalogStore.reasoningSelection(context, active)
            onChanged(active, savedEffort.orEmpty())
        }
    }
}

@Composable
private fun Permissions426Card(context: Context) {
    val agentKeyboard = CyclonePermissionSetup.agentKeyboardEnabled(context)
    val overlay = CyclonePermissionSetup.overlayEnabled(context)
    val exactTiming = CyclonePermissionSetup.exactTimingEnabled(context)
    val calendar = CyclonePermissionSetup.calendarEnabled(context)
    val calendarWrite = CyclonePermissionSetup.calendarWriteEnabled(context)
    val contacts = CyclonePermissionSetup.contactsEnabled(context)
    val microphone = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    Settings426Surface {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Settings426Heading("Typing and screen")
            CyclonePermissionRow(CycloneIcons.Keyboard, "Agent Keyboard", "Type reliably in more apps.", agentKeyboard, if (agentKeyboard) "Manage" else "Enable") {
                open426(context, CyclonePermissionSetup.keyboardSettings())
            }
            CyclonePermissionRow(CycloneIcons.Layers, "Display over apps", "Show task controls over other apps.", overlay, if (overlay) "Manage" else "Allow") {
                open426(context, CyclonePermissionSetup.overlaySettings(context))
            }
            CycloneHairline()
            Settings426Heading("Your info")
            CyclonePermissionRow(CycloneIcons.CalendarMonth, "Calendar", "Read events and add the ones you request.", calendar && calendarWrite, if (calendar && calendarWrite) "Manage" else "Allow") {
                if (!calendar || !calendarWrite) (context as? Activity)?.let { ActivityCompat.requestPermissions(it, arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), 321) }
                else open426(context, CyclonePermissionSetup.appDetails(context))
            }
            CyclonePermissionRow(CycloneIcons.Contacts, "Contacts", "Look up a number or address. Cyclone never changes contacts.", contacts, if (contacts) "Manage" else "Allow") {
                if (!contacts) (context as? Activity)?.let { ActivityCompat.requestPermissions(it, arrayOf(Manifest.permission.READ_CONTACTS), 323) }
                else open426(context, CyclonePermissionSetup.appDetails(context))
            }
            CycloneHairline()
            Settings426Heading("Timing and voice")
            CyclonePermissionRow(CycloneIcons.Schedule, "Precise timing", "Run time-sensitive routines on schedule.", exactTiming, if (exactTiming) "Manage" else "Allow") {
                open426(context, CyclonePermissionSetup.exactTimingSettings(context))
            }
            CyclonePermissionRow(CycloneIcons.Mic, "Voice requests", "Speak directly into Ask Cyclone.", microphone, if (microphone) "Manage" else "Allow") {
                if (!microphone) (context as? Activity)?.let { ActivityCompat.requestPermissions(it, arrayOf(Manifest.permission.RECORD_AUDIO), 322) }
                else open426(context, CyclonePermissionSetup.appDetails(context))
            }
            val assistant = com.cyclone.mobile.setup.SetupCard.ASSISTANT_SHORTCUT
            if (assistant in com.cyclone.mobile.setup.SetupState.cards(context)) {
                val selected = com.cyclone.mobile.setup.SetupState.isOn(context, assistant)
                CyclonePermissionRow(CycloneIcons.Mic, "Assistant shortcut", "Open Cyclone with your phone’s Assistant gesture.", selected, "Set up") {
                    com.cyclone.mobile.setup.SetupState.open(context, assistant)
                }
            }
            Settings426InfoRow(CycloneIcons.ScreenShare, "Screen sharing asks every session", "Android capture consent remains temporary and explicit.")
        }
    }
}

/**
 * Plan 49: Settings → Permissions → Codes. Cyclone fills a code sent by text to this phone's own number, without asking,
 * when the run plainly uses that number. Texts are read in memory only.
 */
@Composable
private fun Codes426Card(context: Context) {
    var tick by remember { mutableStateOf(0) }
    val canRead = remember(tick) { com.cyclone.mobile.codes.AndroidCodes.canReadTexts(context) }
    var on by remember(tick) { mutableStateOf(com.cyclone.mobile.codes.AndroidCodes.enabled(context)) }
    val sims = remember(tick) { com.cyclone.mobile.codes.AndroidCodes.simNumbers(context).map { it.second } }
    var draft by rememberSaveable { mutableStateOf(com.cyclone.mobile.codes.AndroidCodes.confirmed(context).joinToString(", ")) }
    LaunchedEffect(Unit) { tick++ }
    Settings426Surface {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Fill codes from texts", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Only for tasks using this phone’s number.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                CycloneLiquidToggle(on, { next ->
                    on = next
                    com.cyclone.mobile.codes.AndroidCodes.setEnabled(context, next)
                }, modifier = Modifier.semantics { contentDescription = "Fill codes from texts" })
            }
            Text("Never for banking or payments. Texts are read only for that moment and never saved.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CyclonePermissionRow(CycloneIcons.Key, "Read texts", "Needed to read the code. If Android says \"Restricted setting\": App info → ⋮ → Allow restricted settings, then try again.",
                canRead, if (canRead) "Manage" else "Allow") {
                if (!canRead) (context as? Activity)?.let {
                    ActivityCompat.requestPermissions(it, arrayOf(Manifest.permission.READ_SMS, Manifest.permission.READ_PHONE_NUMBERS), 324)
                } else open426(context, CyclonePermissionSetup.appDetails(context))
                tick++
            }
            Text(
                if (sims.isEmpty()) "Your SIM doesn't tell Android its number. Add this phone's number below."
                else "This phone's number from the SIM: ${sims.joinToString(", ")}",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("This phone's numbers (comma separated)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodySmall,
            )
            CycloneLiquidTextAction(
                label = "Save numbers",
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    com.cyclone.mobile.codes.AndroidCodes.setConfirmed(context, draft.split(',', '\n'))
                    draft = com.cyclone.mobile.codes.AndroidCodes.confirmed(context).joinToString(", ")
                    tick++
                },
            )
        }
    }
}

/**
 * Plan 51: Settings → Connectors. Apps on this phone that ask to work with Cyclone. Each is approved by name and signing
 * key, for exactly the things listed; revoking removes its entries and its data on every profile.
 */
@Composable
private fun Connectors426Card(context: Context) {
    var tick by remember { mutableStateOf(0) }
    val found = remember(tick) { runCatching { com.cyclone.mobile.connector.ConnectorDiscovery.discover(context) }.getOrDefault(emptyList()) }
    var armed by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { tick++ }
    Settings426Surface {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Apps that connect to Cyclone", style = MaterialTheme.typography.titleSmall)
            Text(
                "A connector is an app you installed that asks to work with Cyclone on this phone. It can only do what you " +
                    "approve here. It can't create, switch or remove your profiles, control your phone, or see your passwords or codes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (found.isEmpty()) {
                Text("No connector apps are installed.", style = MaterialTheme.typography.bodySmall)
            }
            found.forEach { c ->
                val manifest = c.manifest
                val key = c.packageName
                val pending = if (manifest != null && c.approval != null) manifest.scopes - c.approval.scopes else emptySet()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(manifest?.label ?: c.appLabel, style = MaterialTheme.typography.titleSmall)
                    Text("${c.packageName} · key ${c.certHistory.firstOrNull()?.let(com.cyclone.mobile.connector.ConnectorIdentity::fingerprint) ?: "unknown"}",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val status = when {
                        manifest == null -> c.problem ?: "This app's connector manifest can't be used."
                        c.idConflict -> "Another app uses the same connector name. Remove one of them."
                        c.signerChanged -> "Signed by a different key since you approved it. Blocked until you approve it again."
                        c.approval != null && pending.isNotEmpty() -> "Approved. It now also asks to:"
                        c.approval != null -> "Approved. It may:"
                        else -> "Not approved. It asks to:"
                    }
                    Text(status, style = MaterialTheme.typography.bodySmall)
                    val listed = when {
                        manifest == null -> emptySet()
                        c.approval != null && pending.isNotEmpty() -> pending
                        else -> manifest.scopes
                    }
                    listed.forEach { scope -> Text("• ${scope.plain}", style = MaterialTheme.typography.bodySmall) }
                    if (manifest != null && manifest.unknownScopes.isNotEmpty()) {
                        Text("It also asks for things this Cyclone doesn't know (${manifest.unknownScopes.joinToString(", ")}). Those are ignored.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (manifest != null && !c.idConflict) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (c.approval == null || pending.isNotEmpty()) {
                                CycloneLiquidTextAction(
                                    label = if (armed == key) "Tap again to approve" else if (pending.isNotEmpty()) "Approve the new requests" else "Approve",
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        if (armed != key) {
                                            armed = key
                                        } else {
                                            armed = null
                                            note = runCatching { com.cyclone.mobile.connector.ConnectorRuntime.approve(context, c) }.exceptionOrNull()?.message
                                            tick++
                                        }
                                    },
                                )
                            }
                            if (c.approval != null || c.signerChanged) {
                                CycloneLiquidTextAction(
                                    label = "Revoke",
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        note = runCatching { com.cyclone.mobile.connector.ConnectorRuntime.revoke(context, manifest.id) }.exceptionOrNull()?.message
                                        tick++
                                    },
                                )
                            }
                        }
                    }
                }
            }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun Settings426Readiness(title: String, body: String, ready: Boolean) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ContinuousRoundedRectangle(16.dp),
        color = if (ready) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = if (ready) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Settings426InfoRow(icon: ImageVector, title: String, body: String) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        CycloneMatrixIconTile(size = 40.dp) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun CycloneSettingsChrome(onBack: () -> Unit, onSearch: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AskRoundChip("Back", onBack, size = 48.dp) {
            Icon(CycloneIcons.ArrowLeftRTL, null, Modifier.size(20.dp), tint = AskGlass.Ink)
        }
        if (onSearch != null) Surface(
            onClick = onSearch,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            color = Color(0x99050928),
            contentColor = AskGlass.Ink,
            shape = ContinuousCapsule,
            border = BorderStroke(1.dp, Color.White.copy(alpha = .24f)),
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(CycloneIcons.Search, null, Modifier.size(19.dp))
                Text("Search settings", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Settings426Title(text: String) {
    Text(
        text,
        modifier = Modifier.semantics { heading() },
        style = MaterialTheme.typography.headlineMedium.copy(fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold),
    )
}

@Composable
internal fun Settings426Heading(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        color = AskGlass.Muted,
    )
}

/** A quiet static indigo material: no live per-row blur, in either Full or Lite. */
@Composable
internal fun V5SettingsGroup(focus: Boolean = false, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ContinuousRoundedRectangle(if (focus) 26.dp else 24.dp),
        color = if (focus) Color(0x35252B76) else Color(0x34404489),
        contentColor = AskGlass.Ink,
        border = BorderStroke(1.dp, Color.White.copy(alpha = if (focus) .33f else .17f)),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (focus) .22f else .12f),
                    .44f to Color.White.copy(alpha = if (focus) .16f else .09f),
                    1f to Color.White.copy(alpha = if (focus) .11f else .065f),
                )),
        ) { content() }
    }
}

/** Inset settings row. Plain information rows deliberately have no action or arrow. */
@Composable
internal fun Settings426ActionRow(
    icon: ImageVector,
    title: String,
    detail: String? = null,
    value: String? = null,
    danger: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).background(Color.White.copy(alpha = .13f), ContinuousRoundedRectangle(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(19.dp), tint = AskGlass.Ink)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (danger) Color(0xFFFFC2C0) else AskGlass.Ink)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .84f)) }
        }
        value?.let { Text(it, modifier = Modifier.widthIn(max = 102.dp), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .84f)) }
        if (onClick != null) Icon(CycloneIcons.ChevronRight, null, Modifier.size(16.dp), tint = Color.White.copy(alpha = .70f))
    }
}

@Composable
internal fun Settings426Footer(text: String) {
    Text(text, modifier = Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall,
        color = Color.White.copy(alpha = .84f))
}

@Composable
internal fun Settings426Surface(focus: Boolean = false, content: @Composable () -> Unit) {
    V5SettingsGroup(focus) {
        Box(Modifier.padding(16.dp)) { content() }
    }
}

private fun Settings426DetailSubtitle(section: String): String? = when (section) {
    "Live voice" -> "Voice controls on your phone and in the car."
    "Voice" -> "Choose how Cyclone listens and sounds."
    "Assistant button" -> "Hold the power button, or the home button on phones that have one."
    VISUAL_QUALITY -> "Three looks, from fastest to finest."
    "Working indicator" -> "Choose what shows while Cyclone works."
    "Phone autonomy" -> "Choose when Cyclone should ask."
    "User notes" -> "Give Cyclone context for your tasks."
    "Permissions" -> "Turn on only what you need."
    "Profile engine" -> "Separate spaces for accounts and app data."
    else -> null
}

private fun open426(context: Context, intent: Intent) {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
private fun UserNotes426Card(context: Context, refresh: () -> Unit) {
    val notes = com.cyclone.mobile.brain.UserMdRuntime
    val current = notes.document
    var enabled by rememberSaveable { mutableStateOf(notes.enabled) }
    var me by rememberSaveable { mutableStateOf(current.me) }
    var people by rememberSaveable { mutableStateOf(current.people.joinToString("\n") { "- ${it.name}: ${it.apps.joinToString(", ")}" }) }
    var apps by rememberSaveable { mutableStateOf(current.apps.joinToString("\n") { (job, app) -> "- $job: $app" }) }
    var cues by rememberSaveable { mutableStateOf(current.cues.joinToString("\n") { "- $it" }) }
    var showCues by rememberSaveable { mutableStateOf(false) }
    fun saveNotes() {
        notes.save(context, "# Me\n$me\n# People\n$people\n# Apps\n$apps\n# Cues\n$cues")
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Settings426Surface {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Use in tasks", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Only matching lines are sent, never the whole sheet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                CycloneLiquidToggle(enabled, { on ->
                    enabled = on
                    saveNotes()
                    notes.setEnabled(context, on)
                    refresh()
                }, modifier = Modifier.semantics { contentDescription = "Use notes in tasks" })
            }
        }
        Settings426Surface {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Settings426Heading("Your sheet")
                Notes426Field("Me", "Name, city, preferences", me) { me = it }
                Notes426Field("People", "One per line: Name: Apps", people) { people = it }
                Notes426Field("Apps", "One per line: Task: App", apps) { apps = it }
                CycloneLiquidTextAction(
                    label = if (showCues) "Hide cues" else "Edit cues",
                    onClick = { showCues = !showCues },
                )
                if (showCues) Notes426Field("Cues", "How you want Cyclone to choose", cues) { cues = it }
                CycloneLiquidTextAction(
                    label = "Save notes",
                    prominent = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        saveNotes()
                        refresh()
                    },
                )
                Text(
                    "Cyclone learns People and Apps after runs. It never changes Me.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Notes426Field(label: String, hint: String, text: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = text,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = { Text(hint) },
        modifier = Modifier.fillMaxWidth(),
        minLines = 2,
        maxLines = 6,
        textStyle = MaterialTheme.typography.bodySmall,
    )
}

/** What comes up when you hold the power or home button, and the choice of Cyclone as the phone's assistant. */
@Composable private fun AssistantButton426(context:Context){
    val store=com.cyclone.mobile.ui.overlay.AssistChoice
    val setup=com.cyclone.mobile.setup.SetupState
    // Android's own pages change these; look again when you come back.
    val lifecycle by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    var edit by remember{mutableStateOf(0)}
    val button=remember(context,edit){store.showsButton(context)}
    val voice=remember(context,edit){store.startsVoice(context)}
    val assistant=remember(context,lifecycle){store.isAssistant(context)}
    val microphone=remember(context,lifecycle){setup.isOn(context,com.cyclone.mobile.setup.SetupCard.VOICE)}
    Column(verticalArrangement=Arrangement.spacedBy(14.dp)){
        if(!assistant)Settings426Surface(focus=true){
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text("Cyclone is not your phone's assistant yet",style=MaterialTheme.typography.titleSmall)
                Text("Holding the button opens another assistant now. On Android's next page, tap Default digital assistant app and pick Cyclone.",
                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                CycloneLiquidTextAction(label="Choose Cyclone",modifier=Modifier.fillMaxWidth(),
                    onClick={setup.open(context,com.cyclone.mobile.setup.SetupCard.ASSISTANT_SHORTCUT)})
            }
        }
        Settings426Heading("What opens")
        V5SettingsGroup {
            Column(Modifier.fillMaxWidth().selectableGroup()){
                AssistantOption426(CycloneIcons.Keyboard,"Ask bar","Comes up over the app you are in. You type, or tap the microphone.",!voice){
                    store.startVoice(context,false);edit++ }
                CycloneHairline(Modifier.padding(start=64.dp,end=16.dp))
                AssistantOption426(CycloneIcons.Mic,"Start talking","Cyclone listens at once, over the app you are in.",voice){
                    store.startVoice(context,true);edit++ }
            }
        }
        if(voice&&!microphone)Settings426Surface{
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text("Cyclone may not use the microphone yet, so the Ask bar opens instead.",style=MaterialTheme.typography.bodySmall,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
                CycloneLiquidTextAction(label="Allow the microphone",modifier=Modifier.fillMaxWidth(),
                    onClick={setup.open(context,com.cyclone.mobile.setup.SetupCard.VOICE)})
            }
        }
        if(assistant)V5SettingsGroup{
            Settings426ActionRow(CycloneIcons.Settings,"Your phone's assistant","Change it in Android's settings.",value="Cyclone"){
                setup.open(context,com.cyclone.mobile.setup.SetupCard.ASSISTANT_SHORTCUT) }
        }
        Settings426Footer("Does holding the power button open the power menu? Set it to Digital assistant in Android's Settings, System, Gestures.")
        Settings426Surface {
            Row(verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f).padding(end=12.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Text("Floating button",style=MaterialTheme.typography.titleSmall)
                    Text("A small button over your apps. Work, questions and answers show themselves either way.",
                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                CycloneLiquidToggle(button,{show->store.showButton(context,show);edit++},
                    modifier=Modifier.semantics{contentDescription="Show the floating button"})
            }
        }
    }
}

@Composable private fun AssistantOption426(icon:ImageVector,title:String,detail:String,selected:Boolean,onSelect:()->Unit){
    Row(Modifier.fillMaxWidth().heightIn(min=60.dp).selectable(selected,role=Role.RadioButton,onClick=onSelect)
        .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        CycloneMatrixIconTile(size=36.dp){Box(contentAlignment=Alignment.Center){Icon(icon,null,Modifier.size(20.dp),tint=AskGlass.Ink)}}
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
            Text(title,style=MaterialTheme.typography.titleSmall)
            Text(detail,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if(selected)Icon(CycloneIcons.Check,null,Modifier.size(20.dp))
    }
}
