package io.github.willzy12h.nocturne.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.os.Bundle
import android.content.Intent
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.sp
import io.github.willzy12h.nocturne.R
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.willzy12h.nocturne.core.store.deviceId
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.night.OutcomeKind
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

class MainActivity : ComponentActivity() {
    // Built from this activity's own Application rather than the process-wide default factory, which keeps the first one it saw.
    private val model: AppViewModel by viewModels { viewModelFactory { initializer { AppViewModel(application) } } }
    private var tabRequest by mutableIntStateOf(0)
    private var requestedRemote by mutableStateOf(false)

    private fun consumeTabRequest(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_REMOTE, false) == true) {
            intent.removeExtra(EXTRA_OPEN_REMOTE)
            requestedRemote = true
            tabRequest++
        }
        if (intent?.getBooleanExtra(EXTRA_EDIT_PRESETS, false) == true) {
            intent.removeExtra(EXTRA_EDIT_PRESETS)
            model.presetSheetRequest.value = PresetSheetRequest(intent.getStringExtra(EXTRA_REVIEW_PRESET))
            intent.removeExtra(EXTRA_REVIEW_PRESET)
            requestedRemote = true
            tabRequest++
        }
        if (intent?.getBooleanExtra("openTonight", false) == true) {
            intent.removeExtra("openTonight")
            requestedRemote = false
            tabRequest++
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) consumeTabRequest(intent)
        setContent {
            val settings by model.settings.collectAsStateWithLifecycle()
            val theme = rememberThemePresentation(settings, model::now)
            val dark = theme.palette.tokens.dark
            // The bars are drawn over the app, so their icons follow the app's theme, not the phone's.
            LaunchedEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
                )
            }
            NocturneTheme(settings, theme.at, paletteOverride = theme.palette) {
                NocturneApp(model, tabRequest, requestedRemote)
                ThemeDuePrompt(theme)
            }
        }
    }

    companion object {
        /** Opens Remote with its saved presets, for the widgets' "Edit presets in Nocturne". */
        const val EXTRA_OPEN_REMOTE = "openRemote"
        const val EXTRA_EDIT_PRESETS = "editPresets"
        const val EXTRA_REVIEW_PRESET = "reviewPreset"
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeTabRequest(intent)
    }

    override fun onStart() {
        super.onStart()
        Format.followPhoneClock(this)
        model.onScreenVisible()
    }

    override fun onStop() {
        model.onScreenHidden()
        super.onStop()
    }
}

private enum class Tab(@androidx.annotation.StringRes val label: Int, @androidx.annotation.DrawableRes val icon: Int) {
    TONIGHT(R.string.tab_tonight, R.drawable.ic_nc_moon),
    REMOTE(R.string.tab_remote, R.drawable.ic_nc_remote),
    PROFILES(R.string.tab_profiles, R.drawable.ic_nc_list),
    SETTINGS(R.string.tab_settings, R.drawable.ic_nc_gear),
}

@Serializable
private data class ProfileDraft(val original: Profile, val edited: Profile, val selection: EditorPhaseSelection? = null,
    val futureStartsOnly: Boolean = false)

@androidx.compose.runtime.Composable
private fun NocturneApp(model: AppViewModel, tabRequest: Int, requestedRemote: Boolean) {
    val settings by model.settings.collectAsStateWithLifecycle()
    // Editor drafts and captured dialogues belong to their real or disposable demo session.
    androidx.compose.runtime.CompositionLocalProvider(LocalMotion provides rememberMotionAllowed()) {
        key(settings.demoMode) { SessionApp(model, tabRequest, requestedRemote, rememberIdleCoolDraft(settings.deviceId())) }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@androidx.compose.runtime.Composable
private fun SessionApp(model: AppViewModel, tabRequest: Int, requestedRemote: Boolean, coolDraft: IdleCoolDraft) {
    val configuration = LocalConfiguration.current
    val compactNavigation = configuration.fontScale >= 1.5f && configuration.screenWidthDp < 400
    val view = LocalView.current
    LaunchedEffect(model, view) {
        model.haptics.collect { kind ->
            when (kind) {
                OutcomeKind.ACCEPTED -> view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                OutcomeKind.CONFIRMED -> view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                else -> Unit
            }
        }
    }
    var tab by rememberSaveable { mutableStateOf(Tab.TONIGHT) }
    var scheduleFrom by rememberSaveable { mutableStateOf<Tab?>(null) }
    var weeklyPicker by rememberSaveable { mutableStateOf<Int?>(null) }
    var weeklySelection by rememberSaveable { mutableStateOf<String?>(null) }
    val weeklyScroll = rememberScrollState()
    val profileScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val active by model.activeNight.collectAsStateWithLifecycle()
    if (active != null) androidx.compose.runtime.SideEffect { coolDraft.clear() }
    val tonightScroll = rememberScrollState()
    val navigation = rememberCoroutineScope()
    val review = rememberTonightReview()
    val closeSchedule = {
        scheduleFrom = null
        weeklyPicker = null
        weeklySelection = null
    }
    val openSchedule = { scheduleFrom = tab }
    val setupRequest by model.setupChecklistRequest.collectAsStateWithLifecycle()
    var handledSetupRequest by rememberSaveable { mutableIntStateOf(0) }
    var draftJson by rememberSaveable { mutableStateOf<String?>(null) }
    // Every interrupted editor keeps its own baseline and edits, including profiles not yet saved to the repository.
    var parkedDrafts by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // Tonight's "Restore" opens Settings at the snapshots.
    var backupsRequest by remember { mutableIntStateOf(0) }
    // Tapping Settings while already on it returns to its home, out of any page such as Night history.
    var settingsHomeRequest by remember { mutableIntStateOf(0) }
    var alarmsRequest by remember { mutableIntStateOf(0) }
    // Tonight's "Last night" card opens Settings at Night history.
    var sleepRequest by remember { mutableIntStateOf(0) }
    val editDraft: (Profile, Boolean) -> Unit = { profile, futureStartsOnly ->
        val parked = parkedDrafts.firstOrNull { Json.decodeFromString<ProfileDraft>(it).original.id == profile.id }
        val draft = parked?.let { Json.decodeFromString<ProfileDraft>(it) } ?: ProfileDraft(profile, profile)
        draftJson = Json.encodeToString(draft.copy(futureStartsOnly = futureStartsOnly))
        if (parked != null) parkedDrafts = parkedDrafts - parked
    }
    val edit: (Profile) -> Unit = { editDraft(it, false) }
    val editPhase: (Profile, EditorPhaseSelection) -> Unit = { profile, selection ->
        edit(profile)
        draftJson = draftJson?.let { encoded ->
            val saved = Json.decodeFromString<ProfileDraft>(encoded)
            // A parked draft can have different phase indices from the curve the person just selected.
            Json.encodeToString(saved.copy(selection = selection.takeIf { saved.edited == profile }))
        }
    }
    LaunchedEffect(setupRequest) {
        if (setupRequest != handledSetupRequest) {
            // A fresh ViewModel restarts at zero after saved-state restoration. Consume that
            // reset as well, so its next request is not mistaken for the old consumed request.
            handledSetupRequest = setupRequest
            if (setupRequest > 0 && tab != Tab.SETTINGS) {
                draftJson?.let { parkedDrafts = parkedDrafts + it; draftJson = null }
                closeSchedule()
                tab = Tab.TONIGHT
            }
        }
    }
    val snackbar = remember { SnackbarHostState() }
    var noticeHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    LaunchedEffect(model) {
        model.screenNotices.collect { notice ->
            // Tonight shows the confirmed state itself. Keep failures, uncertainty and other screens audible.
            if (notice.confirmed && (notice.shownOnTonight && tab == Tab.TONIGHT ||
                notice.shownOnControls && (tab == Tab.TONIGHT || tab == Tab.REMOTE)) &&
                draftJson == null && scheduleFrom == null) return@collect
            if (!notice.confirmed) snackbar.showSnackbar(notice.text)
            else if (model.activeNight.value?.identity == notice.night) coroutineScope {
                // Accessibility can keep a previous Start visible long after a confirmed Stop.
                // Cancel only this display job. Queued warnings keep their order and full timeout.
                val bubble = launch { snackbar.showSnackbar(notice.text) }
                val watch = launch {
                    model.activeNight.first { it?.identity != notice.night }
                    bubble.cancel()
                }
                bubble.join()
                watch.cancel()
            }
        }
    }
    LaunchedEffect(tabRequest) {
        if (tabRequest > 0) {
            draftJson?.let {
                parkedDrafts = parkedDrafts + it
                draftJson = null
            }
            closeSchedule()
            model.closeSetupChecklist()
            tab = if (requestedRemote) Tab.REMOTE else Tab.TONIGHT
        }
    }

    var showDeviceReport by rememberSaveable { mutableStateOf(false) }
    draftJson?.let { json ->
        val draft = Json.decodeFromString<ProfileDraft>(json)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = MaxContentWidth)) {
        ProfileEditor(model, draft.original, onDone = { draftJson = null },
            futureStartsOnly = draft.futureStartsOnly, fromTonight = tab == Tab.TONIGHT,
            editDay = weeklyPicker?.takeIf { draft.futureStartsOnly && it in 1..7 }?.let(java.time.DayOfWeek::of),
            onEveningSaved = { id ->
                if (draftJson?.let { Json.decodeFromString<ProfileDraft>(it).original.id } == draft.original.id) {
                    weeklySelection = id
                    draftJson = null
                }
            },
            initialDraft = draft.edited, initialPhase = draft.selection, onDraftChange = { edited ->
                val updated = Json.encodeToString(draft.copy(edited = edited))
                if (draftJson?.let { Json.decodeFromString<ProfileDraft>(it).original.id } == draft.original.id) {
                    draftJson = updated
                } else {
                    // A final edit callback can arrive after Tonight has parked this editor in the same frame.
                    parkedDrafts = parkedDrafts.map { parked ->
                        if (Json.decodeFromString<ProfileDraft>(parked).original.id == draft.original.id) updated else parked
                    }
                }
            })
        } }
        return
    }
    BedJetReportDialog(model, showDeviceReport, onDismiss = { showDeviceReport = false })
    BackHandler(enabled = scheduleFrom != null) {
        if (weeklyPicker != null) { weeklyPicker = null; weeklySelection = null }
        else closeSchedule()
    }
    var scene by rememberSaveable { mutableStateOf<LakeScene?>(null) }
    val lakeTaps = remember { LakeTaps() }
    scene?.let { LakeMoment(it) { scene = null } }
    val bedsideChrome = remember { BedsideChrome() }
    val saved = remember(tab, scheduleFrom, coolDraft.owner) { mutableIntStateOf(0) }
    Scaffold(
        containerColor = if (bedsideChrome.open) androidx.compose.ui.graphics.Color.Black else MaterialTheme.colorScheme.background,
        topBar = { bedsideChrome.Bar {
            Column(Modifier.fillMaxWidth().statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                val tokens = paletteTokens
                androidx.compose.foundation.layout.FlowRow(Modifier.widthIn(max = MaxContentWidth).fillMaxWidth()
                    .padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(Modifier.heightIn(min = 56.dp).testTag("lake-brand").nocturneFocusRing(inside = true).clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null, role = Role.Button, onClickLabel = stringResource(R.string.lake_hint)) {
                            if (lakeTaps.tap(android.os.SystemClock.elapsedRealtime())) {
                                scene = LakeScene.draw(kotlin.random.Random.nextInt(10))
                            }
                        },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(32.dp).background(tokens.accent.copy(alpha = .13f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center) {
                            if (receiptVisible(saved.intValue)) {
                                Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_nc_check), stringResource(R.string.motion_saved),
                                    Modifier.size(22.dp).testTag("setting-saved"), tint = tokens.visible(tokens.connected))
                            } else Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_nc_moon), null,
                                Modifier.size(22.dp), tint = tokens.visible(tokens.accent))
                        }
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, color = tokens.ink)
                    }
                    Box(Modifier.align(Alignment.CenterVertically)) { HeaderTemperatures(model) { showDeviceReport = true } }
                }
                HorizontalDivider(color = tokens.outline)
                ConnectionActionStatus(model, Modifier.widthIn(max = MaxContentWidth).padding(horizontal = 16.dp),
                    inline = scheduleFrom == null && (tab == Tab.REMOTE ||
                        tab == Tab.TONIGHT && active?.isNap != true && active?.isQuickPreset != true))
            }
        } },
        snackbarHost = {
            // The measured message gets its own space above navigation, outside every scroll viewport.
            SnackbarHost(snackbar, Modifier.onSizeChanged { noticeHeight = it.height }) { data ->
                val tokens = paletteTokens
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
                    val style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp)
                    val messageLayout = rememberTextMeasurer().measure(data.visuals.message, style = style,
                        constraints = Constraints(maxWidth = with(density) { (maxWidth - 40.dp).roundToPx().coerceAtLeast(1) }))
                    Surface(color = tokens.menu, contentColor = tokens.ink, shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, tokens.outline), shadowElevation = 8.dp,
                        modifier = Modifier.widthIn(max = 360.dp).testTag("feedback-bubble")) {
                        // Short notices dismiss on a tap; only long explanations need their own scrolling area.
                        if (messageLayout.lineCount <= 2) Text(data.visuals.message, style = style, textAlign = TextAlign.Center,
                            modifier = Modifier.clickable { data.dismiss() }.heightIn(min = 48.dp).wrapContentHeight()
                                .padding(horizontal = 16.dp, vertical = 10.dp))
                        else Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f, fill = false).heightIn(max = (LocalConfiguration.current.screenHeightDp * .25f).dp)
                                .testTag("snackbar-message-scroll").verticalScroll(rememberScrollState())) {
                                Text(data.visuals.message, style = style)
                            }
                            IconButton(onClick = { data.dismiss() }, modifier = Modifier.size(48.dp).testTag("snackbar-dismiss")) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(io.github.willzy12h.nocturne.R.string.snackbar_dismiss))
                            }
                        }
                    }
                }
            }
        },
        bottomBar = { bedsideChrome.Bar {
            Column {
                if (parkedDrafts.isNotEmpty()) {
                    NocturneTextButton(onClick = {
                        // Resume the oldest parked editor first; later drafts remain available after Save or Discard.
                        draftJson = parkedDrafts.first()
                        parkedDrafts = parkedDrafts.drop(1)
                    }) { Text(androidx.compose.ui.res.stringResource(io.github.willzy12h.nocturne.R.string.main_resume_draft)) }
                }
                val tokens = paletteTokens
                val chooseTab: (Tab) -> Unit = { chosen ->
                    model.closeSetupChecklist()
                    if (tab == chosen && chosen == Tab.SETTINGS) settingsHomeRequest++
                    closeSchedule()
                    tab = chosen
                }
                val navigation = Modifier.fillMaxWidth().background(tokens.ground).drawBehind {
                    drawLine(tokens.outline, androidx.compose.ui.geometry.Offset.Zero,
                        androidx.compose.ui.geometry.Offset(size.width, 0f), 1.dp.toPx())
                }.testTag("main-navigation")
                val selectedFill = tokens.accent.copy(alpha = .15f).compositeOver(tokens.ground)
                val selectedInk = tokens.readableText(tokens.accent, selectedFill)
                if (compactNavigation) {
                    Column(navigation.navigationBarsPadding().selectableGroup().padding(horizontal = 8.dp, vertical = 4.dp)) {
                        Tab.entries.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth()) {
                                pair.forEach { item ->
                                    val selected = tab == item
                                    Row(Modifier.weight(1f).heightIn(min = 48.dp)
                                        .background(motionTint(if (selected) selectedFill else tokens.ground), RoundedCornerShape(12.dp))
                                        .nocturneFocusRing(inside = true).selectable(selected, role = Role.Tab) { chooseTab(item) }.padding(horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                        Text(stringResource(item.label), color = motionTint(if (selected) selectedInk else tokens.ink2),
                                            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                        }
                    }
                } else with(remember { TabInk() }) {
                    NavigationBar(containerColor = androidx.compose.ui.graphics.Color.Transparent, tonalElevation = 0.dp,
                        modifier = navigation.tabUnderlay(tab.ordinal, selectedFill)) {
                        Tab.entries.forEach { item ->
                            NavigationBarItem(
                                modifier = Modifier.nocturneFocusRing(inside = true),
                                selected = tab == item, onClick = { chooseTab(item) },
                                icon = { Icon(androidx.compose.ui.res.painterResource(item.icon), null, Modifier.tabIcon(item.ordinal).size(24.dp)) },
                                label = { Text(stringResource(item.label), style = MaterialTheme.typography.bodyMedium,
                                    color = motionTint(if (tab == item) selectedInk else tokens.ink2),
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) },
                                colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                    selectedIconColor = selectedInk, selectedTextColor = selectedInk,
                                    unselectedIconColor = tokens.ink2, unselectedTextColor = tokens.ink2,
                                    indicatorColor = androidx.compose.ui.graphics.Color.Transparent),
                            )
                        }
                    }
                }
            }
        } },
    ) { padding ->
      // Phones use the full width; on tablets and in landscape the content stays a readable column.
      androidx.compose.runtime.CompositionLocalProvider(LocalSettingSaved provides { saved.intValue++ }) {
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
          val modifier = Modifier.widthIn(max = MaxContentWidth)
          // Keep the top and navigation fixed. A scroll-to request must reveal the whole
          // target above even a multi-line accessibility notice, not underneath its dismiss action.
          val feedbackHeight = with(density) { noticeHeight.toDp() }
          val unobscured = modifier.padding(bottom = feedbackHeight)
          val scheduleOrigin = scheduleFrom
          if (scheduleOrigin != null) WeeklyScheduleScreen(model, unobscured, weeklyScroll,
              backLabel = stringResource(scheduleOrigin.label), picker = weeklyPicker, selectedId = weeklySelection,
              onPicker = { day, selection -> weeklyPicker = day; weeklySelection = selection },
              onBack = closeSchedule, onEdit = { editDraft(it, true) })
          else when (tab) {
              Tab.TONIGHT -> TonightScreen(model, modifier, onEdit = edit, onEditPhase = editPhase,
                  onOpenRemote = { tab = Tab.REMOTE }, scroll = tonightScroll, review = review,
                  feedbackHeight = feedbackHeight,
                  onOpenSchedule = openSchedule,
                  onOpenReport = { showDeviceReport = true },
                  onOpenBackups = { tab = Tab.SETTINGS; alarmsRequest = 0; sleepRequest = 0; backupsRequest++ },
                  onOpenAlarmSettings = { tab = Tab.SETTINGS; backupsRequest = 0; sleepRequest = 0; alarmsRequest++ },
                  onOpenSleep = { tab = Tab.SETTINGS; backupsRequest = 0; alarmsRequest = 0; sleepRequest++ })
              Tab.PROFILES -> ProfilesScreen(model, unobscured, onEdit = edit, onOpenSchedule = openSchedule, listState = profileScroll)
              Tab.REMOTE -> RemoteScreen(model, unobscured, coolDraft, bedsideChrome) {
                  tab = Tab.TONIGHT
                  navigation.launch { tonightScroll.scrollTo(0) }
              }
              Tab.SETTINGS -> SettingsScreen(model, unobscured, backupsRequest, alarmsRequest, settingsHomeRequest,
                  onBackupsRequestHandled = { if (backupsRequest == it) backupsRequest = 0 },
                  onAlarmsRequestHandled = { if (alarmsRequest == it) alarmsRequest = 0 },
                  sleepRequest = sleepRequest, onSleepRequestHandled = { if (sleepRequest == it) sleepRequest = 0 },
                      onReturnToTonight = { tab = Tab.TONIGHT })
          }
        }
      }
    }
}

/** The widest a screen's content grows; wider windows centre it. */
internal val MaxContentWidth = 640.dp
