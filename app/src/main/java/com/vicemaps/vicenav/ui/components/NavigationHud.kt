package com.vicemaps.vicenav.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vicemaps.vicenav.config.MapLayerMode
import com.vicemaps.vicenav.config.RecentDestination
import com.vicemaps.vicenav.config.SavedPlace
import com.vicemaps.vicenav.config.SavedPlaceKind
import com.vicemaps.vicenav.config.ThemeMode
import com.vicemaps.vicenav.config.VoiceGuidanceMode
import com.vicemaps.vicenav.routing.TravelMode
import com.vicemaps.vicenav.search.GeocodingRepository
import com.vicemaps.vicenav.i18n.AppLanguage
import com.vicemaps.vicenav.i18n.L10n
import com.vicemaps.vicenav.search.PlaceSuggestion
import com.vicemaps.vicenav.search.QuickSearchCategory
import com.vicemaps.vicenav.ui.drive.NavigationUiState
import com.vicemaps.vicenav.ui.theme.ViceSans
import kotlin.math.abs

// region Explore: Search bar + Quick POI Chips + Settings Dropdown

/**
 * Compact Explore search bar (at least 50 dp, SurfacePanel, 6 dp radius):
 * lens icon on left, placeholder in center (tap enters Searching), vertical divider + settings
 * button on right.
 */
@Composable
fun ExploreSearchBar(
    settingsOpen: Boolean,
    onOpenSearch: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 50.dp)
                .clickable(role = Role.Button, onClick = onOpenSearch)
                .padding(start = 14.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(modifier = Modifier.size(18.dp)) { drawSearchGlyph(HudStyle.Muted) }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = L10n.t("Cerca destinazione..."),
                color = HudStyle.Muted,
                fontSize = 15.sp,
                fontFamily = ViceSans,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(24.dp)
                .background(HudStyle.SubtleBorder),
        )
        BarGlyphButton(
            description = L10n.t("Impostazioni"),
            onClick = onSettingsClick,
            selected = settingsOpen,
        ) { color -> drawTuneGlyph(color) }
    }
}

/**
 * Horizontal row of 5 quick POI chips underneath the Explore search bar.
 */
@Composable
fun QuickCategoryRow(
    onSelectCategory: (QuickSearchCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(QuickSearchCategory.entries) { category ->
            Row(
                modifier = Modifier
                    .clickable(role = Role.Button) { onSelectCategory(category) }
                    .chipTouchTarget(34.dp)
                    .clip(HudStyle.ChipShape)
                    .background(HudStyle.SurfaceSecondary)
                    .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Canvas(modifier = Modifier.size(14.dp)) { drawCategoryGlyph(category, HudStyle.Text) }
                Text(
                    text = L10n.t(category.label),
                    color = HudStyle.Text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = ViceSans,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Compact settings dropdown anchored beneath the right side of the Explore search bar:
 * 1. Position source (GPS / SIM)
 * 2. Map theme (AUTO / GIORNO / NOTTE)
 * 3. Voice guidance (VOCE / BREVE / MUTO)
 */
@Composable
fun QuickSettingsPanel(
    isMockMode: Boolean,
    onSelectGps: () -> Unit,
    onSelectMock: () -> Unit,
    themeMode: ThemeMode,
    onSelectThemeMode: (ThemeMode) -> Unit,
    voiceMode: VoiceGuidanceMode,
    onSelectVoiceMode: (VoiceGuidanceMode) -> Unit,
    poiIconsEnabled: Boolean,
    onTogglePoiIcons: (Boolean) -> Unit,
    cameraSwitchAnimation: Boolean = true,
    onToggleCameraSwitchAnimation: (Boolean) -> Unit = {},
    onOpenOfflineMaps: () -> Unit = {},
    buildings3d: Boolean = true,
    onToggleBuildings3d: (Boolean) -> Unit = {},
    onOpenTripHistory: () -> Unit = {},
    language: AppLanguage = AppLanguage.SYSTEM,
    onSelectLanguage: (AppLanguage) -> Unit = {},
    voiceVolume: Float = 1f,
    onSelectVoiceVolume: (Float) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .heightIn(max = 560.dp)
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
            .blockTouches()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        HudLabel(text = L10n.t("Lingua"), color = HudStyle.Muted, fontSize = 12.sp, letterSpacing = 0.8.sp)
        HudTabs(
            labels = AppLanguage.entries.map { it.nativeName.ifEmpty { L10n.t("Auto") } },
            selectedIndex = language.ordinal,
            onSelect = { index -> onSelectLanguage(AppLanguage.entries[index]) },
        )

        Spacer(modifier = Modifier.height(6.dp))
        HudLabel(text = L10n.t("Sorgente posizione"), color = HudStyle.Muted, fontSize = 12.sp, letterSpacing = 0.8.sp)
        ModeSwitch(isMockMode = isMockMode, onSelectGps = onSelectGps, onSelectMock = onSelectMock)

        Spacer(modifier = Modifier.height(6.dp))
        HudLabel(text = L10n.t("Tema mappa"), color = HudStyle.Muted, fontSize = 12.sp, letterSpacing = 0.8.sp)
        ThemeModeSwitch(mode = themeMode, onSelect = onSelectThemeMode)

        Spacer(modifier = Modifier.height(6.dp))
        HudLabel(text = L10n.t("Guida vocale"), color = HudStyle.Muted, fontSize = 12.sp, letterSpacing = 0.8.sp)
        VoiceModeSwitch(mode = voiceMode, onSelect = onSelectVoiceMode)

        if (voiceMode != VoiceGuidanceMode.MUTED) {
            Spacer(modifier = Modifier.height(6.dp))
            HudLabel(text = L10n.t("Volume voce"), color = HudStyle.Muted, fontSize = 12.sp, letterSpacing = 0.8.sp)
            HudTabs(
                labels = VOICE_VOLUMES.map { "${(it * 100).toInt()}%" },
                selectedIndex = VOICE_VOLUMES.indices.minBy { abs(VOICE_VOLUMES[it] - voiceVolume) },
                onSelect = { index -> onSelectVoiceVolume(VOICE_VOLUMES[index]) },
                descriptions = VOICE_VOLUMES.map { L10n.f("Volume voce {0} per cento", (it * 100).toInt()) },
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        HudLabel(text = L10n.t("Icone POI"), color = HudStyle.Muted, fontSize = 12.sp, letterSpacing = 0.8.sp)
        HudTabs(
            labels = listOf(L10n.t("On"), L10n.t("Off")),
            selectedIndex = if (poiIconsEnabled) 0 else 1,
            onSelect = { index -> onTogglePoiIcons(index == 0) },
            descriptions = listOf(L10n.t("Mostra icone POI"), L10n.t("Nascondi icone POI")),
        )

        Spacer(modifier = Modifier.height(6.dp))
        HudLabel(text = L10n.t("Animazione camera"), color = HudStyle.Muted, fontSize = 12.sp, letterSpacing = 0.8.sp)
        HudTabs(
            labels = listOf(L10n.t("On"), L10n.t("Off")),
            selectedIndex = if (cameraSwitchAnimation) 0 else 1,
            onSelect = { index -> onToggleCameraSwitchAnimation(index == 0) },
            descriptions = listOf(L10n.t("Animazione camera attiva"), L10n.t("Animazione camera disattivata")),
        )

        Spacer(modifier = Modifier.height(6.dp))
        HudLabel(text = L10n.t("Edifici 3D"), color = HudStyle.Muted, fontSize = 12.sp, letterSpacing = 0.8.sp)
        HudTabs(
            labels = listOf(L10n.t("On"), L10n.t("Off")),
            selectedIndex = if (buildings3d) 0 else 1,
            onSelect = { index -> onToggleBuildings3d(index == 0) },
            descriptions = listOf(L10n.t("Edifici alla loro altezza reale"), L10n.t("Edifici bassi")),
        )

        Spacer(modifier = Modifier.height(6.dp))
        HudLabel(text = L10n.t("Mappe offline"), color = HudStyle.Muted, fontSize = 12.sp, letterSpacing = 0.8.sp)
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .clip(HudStyle.ChipShape)
                .background(HudStyle.SurfaceSecondary)
                .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
                .clickable(role = Role.Button, onClick = onOpenOfflineMaps)
                .semantics { contentDescription = L10n.t("Apri mappe offline") }
                .heightIn(min = MinTouchTarget)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            HudLabel(text = L10n.t("Scarica aree"), color = HudStyle.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }

        Spacer(modifier = Modifier.height(12.dp))
        HudLabel(text = L10n.t("Viaggi"), color = HudStyle.Muted, fontSize = 12.sp, letterSpacing = 0.8.sp)
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .clip(HudStyle.ChipShape)
                .background(HudStyle.SurfaceSecondary)
                .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
                .clickable(role = Role.Button, onClick = onOpenTripHistory)
                .semantics { contentDescription = L10n.t("Apri cronologia viaggi") }
                .heightIn(min = MinTouchTarget)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            HudLabel(text = L10n.t("Cronologia viaggi"), color = HudStyle.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// endregion

/** "Auto" is both the automatic setting and the car in Italian, but not in the other languages. */
private fun travelModeText(mode: TravelMode, label: String): String =
    if (mode == TravelMode.CAR && !L10n.isItalian) L10n.t("Automobile") else L10n.t(label)

private val VOICE_VOLUMES = listOf(0.4f, 0.7f, 1f)

// region Searching: Active Input Bar + Photon Results / Recents Dropdown

@Composable
fun ActiveSearchBar(
    query: String,
    isLoading: Boolean,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onSearchAction: () -> Unit,
    onVoiceInput: () -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    placeholder: String = L10n.t("Cerca destinazione..."),
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
            .blockTouches(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarGlyphButton(description = L10n.t("Torna alla mappa"), onClick = onBack) { color ->
                drawBackArrowGlyph(color)
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = HudStyle.Text, fontSize = 15.sp, fontFamily = ViceSans),
                cursorBrush = SolidColor(HudStyle.Pink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = { onSearchAction() },
                    onDone = { onSearchAction() },
                ),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.key == Key.Enter || event.key == Key.NumPadEnter) {
                            when (event.type) {
                                KeyEventType.KeyDown -> true
                                KeyEventType.KeyUp -> {
                                    onSearchAction()
                                    true
                                }
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
                    .semantics { contentDescription = L10n.t("Cerca destinazione") },
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = placeholder,
                                color = HudStyle.Muted,
                                fontSize = 15.sp,
                                fontFamily = ViceSans,
                                maxLines = 1,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            if (query.isNotEmpty()) {
                BarGlyphButton(description = L10n.t("Cancella testo"), onClick = { onQueryChange("") }) { color ->
                    drawCloseGlyph(color)
                }
            }
            BarGlyphButton(description = L10n.t("Cerca con la voce"), onClick = onVoiceInput) { color ->
                drawMicGlyph(color)
            }
        }
        if (isLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = HudStyle.Pink,
                trackColor = Color.Transparent,
            )
        }
    }
}

@Composable
fun MapLayersButton(
    layersOpen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ActionSquareButton(
        description = L10n.t("Livelli mappa"),
        onClick = onClick,
        highlightBorder = layersOpen,
        modifier = modifier,
    ) { color -> drawLayersGlyph(color) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapLayersPanel(
    selected: MapLayerMode,
    onSelect: (MapLayerMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
            .blockTouches()
            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 6.dp),
    ) {
        HudLabel(text = L10n.t("Livelli mappa"), color = HudStyle.Muted, fontSize = 12.sp, letterSpacing = 0.8.sp)
        Spacer(modifier = Modifier.height(2.dp))
        FlowRow(modifier = Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MapLayerMode.entries.forEach { mode ->
                val isSelected = mode == selected
                Box(
                    modifier = Modifier
                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(mode) })
                        .semantics { contentDescription = L10n.f("Livello mappa {0}", L10n.t(mode.label)) }
                        .chipTouchTarget(36.dp)
                        .clip(HudStyle.ChipShape)
                        .background(if (isSelected) HudStyle.SelectedFill else HudStyle.SurfaceSecondary)
                        .border(
                            1.dp,
                            if (isSelected) HudStyle.Pink else HudStyle.SubtleBorder,
                            HudStyle.ChipShape,
                        )
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = L10n.t(mode.label),
                        color = if (isSelected) HudStyle.SelectedText else HudStyle.Text,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                        fontFamily = ViceSans,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun SearchResultsDropdown(
    searching: NavigationUiState.Searching,
    recents: List<RecentDestination>,
    onSelectSuggestion: (PlaceSuggestion) -> Unit,
    onSelectRecent: (RecentDestination) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onToggleSort: () -> Unit,
    modifier: Modifier = Modifier,
    savedPlaces: List<SavedPlace> = emptyList(),
    onSelectSavedPlace: (SavedPlace) -> Unit = {},
    onPickHomeOrWork: (SavedPlaceKind) -> Unit = {},
    onRemoveSavedPlace: (SavedPlace) -> Unit = {},
    onSelectAlongRouteCategory: (QuickSearchCategory) -> Unit = {},
    onShowOnMap: (() -> Unit)? = null,
    onSelectCategorySuggestion: (String) -> Unit = {},
    onToggleOpenNow: () -> Unit = {},
    recentSearches: List<String> = emptyList(),
    onSelectRecentSearch: (String) -> Unit = {},
    onClearHistory: () -> Unit = {},
    onRenameSavedPlace: (SavedPlace) -> Unit = {},
    onRetry: () -> Unit = {},
) {
    val showRecents = searching.query.isBlank() && searching.activeCategory == null
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
            .blockTouches()
            .heightIn(max = 380.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        if (!showRecents && searching.activeCategory == null && searching.categorySuggestions.isNotEmpty()) {
            searching.categorySuggestions.forEach { label ->
                CategorySuggestionRow(label = label, onClick = { onSelectCategorySuggestion(label) })
                RowDivider()
            }
        }
        when {
            showRecents && searching.addStopDuringNavigation -> {
                Text(
                    text = L10n.t("CERCA LUNGO IL PERCORSO"),
                    color = HudStyle.Muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = ViceSans,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 6.dp),
                )
                QuickCategoryRow(
                    onSelectCategory = onSelectAlongRouteCategory,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
            showRecents && searching.savedPlacePickerKind != null -> {
                val label = if (searching.savedPlacePickerKind == SavedPlaceKind.HOME) L10n.t("Casa") else L10n.t("Lavoro")
                StatusRow(L10n.f("Digita l'indirizzo per impostare {0}", label))
            }
            showRecents -> {
                if (!searching.addStopMode) {
                    val home = savedPlaces.firstOrNull { it.kind == SavedPlaceKind.HOME }
                    val work = savedPlaces.firstOrNull { it.kind == SavedPlaceKind.WORK }
                    val favorites = savedPlaces.filter { it.kind == SavedPlaceKind.FAVORITE }
                    Text(
                        text = L10n.t("LUOGHI SALVATI"),
                        color = HudStyle.Muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = ViceSans,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 6.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SavedShortcutChip(
                            label = L10n.t("Casa"),
                            subtitle = home?.title ?: L10n.t("Imposta"),
                            modifier = Modifier.weight(1f),
                            onClick = { if (home != null) onSelectSavedPlace(home) else onPickHomeOrWork(SavedPlaceKind.HOME) },
                        )
                        SavedShortcutChip(
                            label = L10n.t("Lavoro"),
                            subtitle = work?.title ?: L10n.t("Imposta"),
                            modifier = Modifier.weight(1f),
                            onClick = { if (work != null) onSelectSavedPlace(work) else onPickHomeOrWork(SavedPlaceKind.WORK) },
                        )
                    }
                    favorites.forEach { place ->
                        SavedFavoriteRow(
                            place = place,
                            onClick = { onSelectSavedPlace(place) },
                            onRename = { onRenameSavedPlace(place) },
                            onRemove = { onRemoveSavedPlace(place) },
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    RowDivider()
                }
                val hasHistory = recents.isNotEmpty() || recentSearches.isNotEmpty()
                if (hasHistory && !searching.addStopMode) {
                    HistoryHeader(onClear = onClearHistory)
                    recentSearches.forEach { text ->
                        RecentSearchRow(text = text, onClick = { onSelectRecentSearch(text) })
                    }
                }
                if (!hasHistory) {
                    StatusRow(L10n.t("Digita almeno 3 caratteri o tieni premuto sulla mappa"))
                } else if (recents.isNotEmpty()) {
                    Text(
                        text = L10n.t("DESTINAZIONI RECENTI"),
                        color = HudStyle.Muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = ViceSans,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp),
                    )
                    recents.forEachIndexed { index, recent ->
                        RecentRow(
                            recent = recent,
                            onClick = { onSelectRecent(recent) },
                            onRemove = { onRemoveRecent(recent.id) },
                        )
                        if (index < recents.lastIndex) RowDivider()
                    }
                }
            }
            searching.errorMessage != null -> {
                StatusRow(searching.errorMessage)
                HudActionButton(
                    label = L10n.t("Riprova"),
                    onClick = onRetry,
                    primary = true,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                )
            }
            searching.suggestions.isNotEmpty() -> {
                val visible = searching.visibleSuggestions()
                if (searching.suggestions.size > 1) {
                    SortFilterRow(
                        sortByDistance = searching.sortByDistance,
                        onToggle = onToggleSort,
                        onShowOnMap = onShowOnMap,
                        openNowOnly = searching.openNowOnly,
                        onToggleOpenNow = onToggleOpenNow,
                    )
                    RowDivider()
                }
                if (visible.isEmpty()) {
                    StatusRow(
                        if (searching.suggestions.none { it.openingHours != null }) {
                            L10n.t("Orari non ancora disponibili per questi risultati")
                        } else {
                            L10n.t("Nessun risultato aperto ora")
                        },
                    )
                }
                val shown = if (searching.sortByDistance) {
                    visible.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
                } else {
                    visible
                }.take(GeocodingRepository.NEARBY_LIMIT)
                shown.forEachIndexed { index, suggestion ->
                    SuggestionRow(
                        suggestion = suggestion,
                        onClick = { onSelectSuggestion(suggestion) },
                    )
                    if (index < shown.lastIndex) RowDivider()
                }
            }
            searching.isLoading -> StatusRow(L10n.t("Ricerca in corso..."))
            searching.noResults -> StatusRow(L10n.t("Nessun risultato trovato"))
            else -> StatusRow(L10n.t("Continua a scrivere per cercare..."))
        }
    }
}

/** "Search nearby" row for a category keyword, like the Google Maps autocomplete. */
@Composable
private fun CategorySuggestionRow(
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = MinTouchTarget)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(16.dp)) { drawSearchGlyph(HudStyle.Pink) }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = L10n.t(label),
            color = HudStyle.Text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = ViceSans,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = L10n.t("NELLE VICINANZE"),
            color = HudStyle.Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = ViceSans,
            letterSpacing = 0.6.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun SuggestionRow(
    suggestion: PlaceSuggestion,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = MinTouchTarget)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(16.dp)) { drawPinGlyph(HudStyle.Muted) }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = suggestion.title,
                color = HudStyle.Text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = ViceSans,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (suggestion.subtitle.isNotBlank()) {
                Text(
                    text = suggestion.subtitle,
                    color = HudStyle.Muted,
                    fontSize = 12.sp,
                    fontFamily = ViceSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OpenStatusLabel(openingHours = suggestion.openingHours)
        }
        suggestion.distanceMeters?.let { dist ->
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = formatDistance(dist),
                color = HudStyle.Text,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = ViceSans,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SavedShortcutChip(
    label: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(HudStyle.ChipShape)
            .background(HudStyle.SurfaceSecondary)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = HudStyle.Text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = ViceSans,
            maxLines = 1,
        )
        Text(
            text = subtitle,
            color = if (subtitle == L10n.t("Imposta")) HudStyle.Pink else HudStyle.Muted,
            fontSize = 11.sp,
            fontFamily = ViceSans,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SavedFavoriteRow(
    place: SavedPlace,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 14.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(16.dp)) { drawPinGlyph(HudStyle.Pink) }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = place.title,
                color = HudStyle.Text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = ViceSans,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (place.subtitle.isNotBlank()) {
                Text(
                    text = place.subtitle,
                    color = HudStyle.Muted,
                    fontSize = 11.sp,
                    fontFamily = ViceSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(MinTouchTarget)
                .clickable(role = Role.Button, onClick = onRename)
                .semantics { contentDescription = L10n.f("Rinomina {0}", place.title) },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(15.dp)) { drawPencilGlyph(HudStyle.Muted) }
        }
        Box(
            modifier = Modifier
                .size(MinTouchTarget)
                .clickable(role = Role.Button, onClick = onRemove)
                .semantics { contentDescription = L10n.t("Rimuovi luogo salvato") },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(12.dp)) { drawCloseGlyph(HudStyle.Muted) }
        }
    }
}

/** "Ricerche e destinazioni recenti" title with the button that forgets them. */
@Composable
private fun HistoryHeader(onClear: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HudLabel(
            text = L10n.t("Cronologia ricerche"),
            color = HudStyle.Muted,
            fontSize = 12.sp,
            letterSpacing = 0.8.sp,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .heightIn(min = MinTouchTarget)
                .clickable(role = Role.Button, onClick = onClear)
                .semantics { contentDescription = L10n.t("Svuota ricerche e destinazioni recenti") }
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            HudLabel(text = L10n.t("Svuota"), color = HudStyle.Pink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RecentSearchRow(text: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = MinTouchTarget)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(16.dp)) { drawSearchGlyph(HudStyle.Muted) }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = text,
            color = HudStyle.Text,
            fontSize = 15.sp,
            fontFamily = ViceSans,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RecentRow(
    recent: RecentDestination,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 14.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(16.dp)) { drawClockGlyph(HudStyle.Muted) }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = recent.title,
                color = HudStyle.Text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = ViceSans,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (recent.subtitle.isNotBlank()) {
                Text(
                    text = recent.subtitle,
                    color = HudStyle.Muted,
                    fontSize = 12.sp,
                    fontFamily = ViceSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(MinTouchTarget)
                .clickable(role = Role.Button, onClick = onRemove)
                .semantics { contentDescription = L10n.t("Rimuovi dai recenti") },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(12.dp)) { drawCloseGlyph(HudStyle.Muted) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SortFilterRow(
    sortByDistance: Boolean,
    onToggle: () -> Unit,
    onShowOnMap: (() -> Unit)? = null,
    openNowOnly: Boolean = false,
    onToggleOpenNow: () -> Unit = {},
) {
    // Wraps on more lines with large fonts, so "Mappa" is never pushed out.
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HudLabel(
            text = L10n.t("Filtra"),
            color = HudStyle.Muted,
            fontSize = 11.sp,
            letterSpacing = 0.8.sp,
            modifier = Modifier.align(Alignment.CenterVertically),
        )
        HudToggleChip(label = L10n.t("Più vicini"), selected = sortByDistance, onClick = onToggle)
        HudToggleChip(label = L10n.t("Aperto ora"), selected = openNowOnly, onClick = onToggleOpenNow)
        if (onShowOnMap != null) {
            Row(
                modifier = Modifier
                    .clickable(role = Role.Button, onClick = onShowOnMap)
                    .chipTouchTarget(30.dp)
                    .clip(HudStyle.ChipShape)
                    .background(HudStyle.SurfaceSecondary)
                    .border(1.dp, HudStyle.Pink, HudStyle.ChipShape)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = L10n.t("Mappa"),
                    color = HudStyle.Pink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = ViceSans,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun RowDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .height(1.dp)
            .background(HudStyle.SubtleBorder),
    )
}

@Composable
private fun StatusRow(text: String) {
    Text(
        text = text,
        color = HudStyle.Muted,
        fontSize = 13.sp,
        fontFamily = ViceSans,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
    )
}

// endregion

// region RoutePreview: Back button + Bottom Sheet Card

@Composable
fun MapBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(MinTouchTarget)
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = L10n.t("Indietro") },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(20.dp)) { drawBackArrowGlyph(HudStyle.Text) }
    }
}

/** Four square chips to switch travel profile (car, transit, foot, bike). */
@Composable
private fun TravelModeSelector(
    selected: TravelMode,
    onSelect: (TravelMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TravelMode.entries.forEach { mode ->
            val isSelected = mode == selected
            val label = travelModeText(mode, mode.chipLabel)
            Row(
                modifier = Modifier
                    // Longer words ("Transports") get more room, so none is cut.
                    .weight(4f + label.length)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(mode) })
                    .semantics { contentDescription = L10n.f("Percorso in {0}", travelModeText(mode, mode.label)) }
                    .chipTouchTarget(36.dp)
                    .clip(HudStyle.ChipShape)
                    .background(if (isSelected) HudStyle.SelectedFill else HudStyle.SurfaceSecondary)
                    .border(
                        1.dp,
                        if (isSelected) HudStyle.Pink else HudStyle.SubtleBorder,
                        HudStyle.ChipShape,
                    )
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Canvas(modifier = Modifier.size(15.dp)) {
                    drawTravelModeGlyph(mode, if (isSelected) HudStyle.SelectedText else HudStyle.Text)
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = label,
                    color = if (isSelected) HudStyle.SelectedText else HudStyle.Text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = ViceSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Small toggle chip for car route filters (Evita pedaggi / Evita autostrade). */
@Composable
private fun FilterChipButton(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textColor = when {
        !enabled -> HudStyle.Muted
        selected -> HudStyle.SelectedText
        else -> HudStyle.Text
    }
    Box(
        modifier = modifier
            .toggleable(value = selected, enabled = enabled, role = Role.Switch, onValueChange = { onClick() })
            .chipTouchTarget(34.dp)
            .clip(HudStyle.ChipShape)
            .background(if (selected) HudStyle.SelectedFill else HudStyle.SurfaceSecondary)
            .border(1.dp, if (selected) HudStyle.Pink else HudStyle.SubtleBorder, HudStyle.ChipShape)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            fontFamily = ViceSans,
            textAlign = TextAlign.Center,
            lineHeight = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Compact bottom sheet card for RoutePreview:
 * - 2 dp pink accent line across top edge
 * - Destination name + subtitle
 * - Travel mode selector (auto, mezzi, piedi, bici)
 * - Large ETA duration + total distance & arrival clock (or loading/error state)
 * - Side-by-side "ANNULLA" (0.35) + primary pink "AVVIA" (0.65) buttons
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoutePreviewCard(
    preview: NavigationUiState.RoutePreview,
    onStart: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onSelectRouteOption: (Int) -> Unit,
    onAddStop: () -> Unit,
    onRemoveStop: (Int) -> Unit,
    onSelectTravelMode: (TravelMode) -> Unit,
    isOverviewMode: Boolean = false,
    onToggleOverview: () -> Unit = {},
    avoidTolls: Boolean = false,
    avoidMotorways: Boolean = false,
    onToggleAvoidTolls: () -> Unit = {},
    onToggleAvoidMotorways: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    HudPanel(
        modifier = modifier.fillMaxWidth(),
        topAccent = true,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Only the details scroll, so the buttons stay visible on short screens.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = preview.destination.title,
                    color = HudStyle.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = ViceSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (preview.destination.subtitle.isNotBlank()) {
                    Text(
                        text = preview.destination.subtitle,
                        color = HudStyle.Muted,
                        fontSize = 12.sp,
                        fontFamily = ViceSans,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // On their own line: next to the title they left it no room with large fonts.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val canToggleOverview = preview.route != null && !preview.isLoading
                    Box(
                        modifier = Modifier
                            .clickable(enabled = canToggleOverview, role = Role.Button, onClick = onToggleOverview)
                            .semantics {
                                contentDescription = if (isOverviewMode) L10n.t("Mostra la destinazione") else L10n.t("Mostra tutto il percorso")
                            }
                            .chipTouchTarget(32.dp)
                            .clip(HudStyle.ChipShape)
                            .background(if (isOverviewMode) HudStyle.SelectedFill else HudStyle.SurfaceSecondary)
                            .border(
                                1.dp,
                                when {
                                    isOverviewMode -> HudStyle.Pink
                                    else -> HudStyle.SubtleBorder
                                },
                                HudStyle.ChipShape,
                            )
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = L10n.t("PANORAMICA"),
                            color = when {
                                !canToggleOverview -> HudStyle.Muted
                                isOverviewMode -> HudStyle.SelectedText
                                else -> HudStyle.Text
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = ViceSans,
                            letterSpacing = 0.6.sp,
                            maxLines = 1,
                        )
                    }
                    if (preview.mode != TravelMode.TRANSIT) {
                        Box(
                            modifier = Modifier
                                .clickable(enabled = !preview.isLoading, role = Role.Button, onClick = onAddStop)
                                .chipTouchTarget(32.dp)
                                .clip(HudStyle.ChipShape)
                                .background(HudStyle.SurfaceSecondary)
                                .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = L10n.t("+ TAPPA"),
                                color = if (preview.isLoading) HudStyle.Muted else HudStyle.Text,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = ViceSans,
                                letterSpacing = 0.6.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (preview.stops.isNotEmpty()) {
                    preview.stops.forEachIndexed { index, stop ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${index + 1}",
                                color = HudStyle.Pink,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = ViceSans,
                                modifier = Modifier.width(18.dp),
                            )
                            Text(
                                text = stop.title,
                                color = HudStyle.Text,
                                fontSize = 13.sp,
                                fontFamily = ViceSans,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .size(MinTouchTarget)
                                    .clip(HudStyle.ChipShape)
                                    .clickable(enabled = !preview.isLoading, role = Role.Button) {
                                        onRemoveStop(index)
                                    }
                                    .semantics { contentDescription = L10n.f("Rimuovi tappa {0}", stop.title) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Canvas(modifier = Modifier.size(12.dp)) { drawCloseGlyph(HudStyle.Muted) }
                            }
                        }
                    }
                }
                TravelModeSelector(
                    selected = preview.mode,
                    onSelect = onSelectTravelMode,
                )
                if (preview.mode == TravelMode.CAR) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChipButton(
                            label = L10n.t("Evita pedaggi"),
                            selected = avoidTolls,
                            enabled = !preview.isLoading,
                            onClick = onToggleAvoidTolls,
                            modifier = Modifier.weight(1f),
                        )
                        FilterChipButton(
                            label = L10n.t("Evita autostrade"),
                            selected = avoidMotorways,
                            enabled = !preview.isLoading,
                            onClick = onToggleAvoidMotorways,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                when {
                    preview.isLoading -> {
                        Text(
                            text = if (preview.mode == TravelMode.TRANSIT) L10n.t("Cerco mezzi pubblici...") else L10n.t("Calcolo percorso..."),
                            color = HudStyle.Muted,
                            fontSize = 14.sp,
                            fontFamily = ViceSans,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = HudStyle.Pink,
                            trackColor = HudStyle.SubtleBorder,
                        )
                    }
                    preview.errorMessage != null -> {
                        Text(
                            text = preview.errorMessage,
                            color = HudStyle.DangerRed,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = ViceSans,
                        )
                    }
                    preview.route != null -> {
                        val summary = preview.route.summary
                        if (summary.isNotBlank()) {
                            Text(
                                text = summary,
                                color = HudStyle.Pink,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = ViceSans,
                                letterSpacing = 0.4.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                        }
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = formatTravelTime(preview.route.totalDurationSeconds),
                                color = HudStyle.Text,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = ViceSans,
                                modifier = Modifier.alignByBaseline(),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            val arrivalClock = preview.route.arrivalEpochMillis?.let(::formatEpochClock)
                                ?: formatArrivalClock(preview.route.totalDurationSeconds)
                            Text(
                                text = L10n.f("{0}  •  Arrivo {1}", formatDistance(preview.route.totalDistanceMeters), arrivalClock),
                                color = HudStyle.Muted,
                                fontSize = 14.sp,
                                fontFamily = ViceSans,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.alignByBaseline(),
                            )
                        }
                        val showOffline = preview.route.isOffline
                        if (showOffline || preview.weather != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (showOffline) OfflineRouteTag()
                                preview.weather?.let { WeatherChip(forecast = it) }
                            }
                        }
                        preview.elevation?.let { profile ->
                            Spacer(modifier = Modifier.height(8.dp))
                            ElevationSummary(profile = profile)
                        }
                    }
                }
                if (!preview.isLoading && preview.routeOptions.size > 1) {
                    Spacer(modifier = Modifier.height(3.dp))
                    val fastestDuration = preview.routeOptions.minOf { it.totalDurationSeconds }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        preview.routeOptions.forEachIndexed { index, option ->
                            val selected = index == preview.selectedRouteIndex
                            val title = option.summary.ifBlank { L10n.f("Via {0}", index + 1) }
                            val delta = formatDeltaMinutes(option.totalDurationSeconds - fastestDuration)
                            val timeLabel = if (option.totalDurationSeconds > fastestDuration + 30.0 && delta.isNotEmpty()) {
                                delta
                            } else {
                                formatTravelTime(option.totalDurationSeconds)
                            }
                            Row(
                                modifier = Modifier
                                    .selectable(
                                        selected = selected,
                                        role = Role.RadioButton,
                                        onClick = { onSelectRouteOption(index) },
                                    )
                                    .chipTouchTarget(34.dp)
                                    .clip(HudStyle.ChipShape)
                                    .background(if (selected) HudStyle.SelectedFill else HudStyle.SurfaceSecondary)
                                    .border(
                                        1.dp,
                                        if (selected) HudStyle.Pink else HudStyle.SubtleBorder,
                                        HudStyle.ChipShape,
                                    )
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "$title · $timeLabel",
                                    color = if (selected) HudStyle.SelectedText else HudStyle.Text,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = ViceSans,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(0.35f)
                        .heightIn(min = MinTouchTarget)
                        .clip(HudStyle.PanelShape)
                        .background(HudStyle.SurfaceSecondary)
                        .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
                        .clickable(role = Role.Button, onClick = onCancel),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = L10n.t("ANNULLA"),
                        color = HudStyle.Text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = ViceSans,
                    )
                }
                if (preview.errorMessage != null) {
                    Box(
                        modifier = Modifier
                            .weight(0.65f)
                            .heightIn(min = MinTouchTarget)
                            .clip(HudStyle.PanelShape)
                            .background(HudStyle.Pink)
                            .clickable(role = Role.Button, onClick = onRetry),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = L10n.t("RIPROVA"),
                            color = HudInk,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = ViceSans,
                        )
                    }
                } else {
                    val canStart = preview.route != null && !preview.isLoading
                    Row(
                        modifier = Modifier
                            .weight(0.65f)
                            .heightIn(min = MinTouchTarget)
                            .clip(HudStyle.PanelShape)
                            .background(if (canStart) HudStyle.Pink else HudStyle.SurfaceSecondary)
                            .clickable(enabled = canStart, role = Role.Button, onClick = onStart),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Canvas(modifier = Modifier.size(16.dp)) {
                            drawNavArrowGlyph(if (canStart) HudInk else HudStyle.Muted)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = L10n.t("AVVIA"),
                            color = if (canStart) HudInk else HudStyle.Muted,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = ViceSans,
                        )
                    }
                }
            }
        }
    }
}

// endregion

// region Navigating: Right Action Column + Bottom ETA Bar + Arrived Card

/**
 * Right-side quick controls during active guidance (48 dp square dark buttons, 10 dp spacing):
 * 1. Audio TTS mode (VOCE / BREVE / MUTO)
 * 2. Route Overview toggle
 * (Recenter lives bottom-right, always visible, like in Explore.)
 */
@Composable
fun NavigationRightActions(
    voiceMode: VoiceGuidanceMode,
    isOverviewMode: Boolean,
    onCycleVoice: () -> Unit,
    onToggleOverview: () -> Unit,
    modifier: Modifier = Modifier,
    onAddStopDuringNavigation: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.End,
    ) {
        ActionSquareButton(
            description = when (voiceMode) {
                VoiceGuidanceMode.FULL_VOICE -> L10n.t("Voce attiva, tocca per modalità breve")
                VoiceGuidanceMode.ALERTS_ONLY -> L10n.t("Solo avvisi brevi, tocca per silenziare")
                VoiceGuidanceMode.MUTED -> L10n.t("Audio muto, tocca per riattivare la voce")
            },
            onClick = onCycleVoice,
        ) { color -> drawVoiceGlyph(voiceMode, color) }

        ActionSquareButton(
            description = if (isOverviewMode) L10n.t("Torna alla vista 3D") else L10n.t("Panoramica percorso"),
            onClick = onToggleOverview,
            highlightBorder = isOverviewMode,
        ) { color -> drawOverviewGlyph(color) }

        if (onAddStopDuringNavigation != null) {
            ActionSquareButton(
                description = L10n.t("Cerca lungo il percorso"),
                onClick = onAddStopDuringNavigation,
            ) { color -> drawSearchGlyph(color) }
        }
    }
}

/** Height of [NavigationEtaBar] at the normal font size. */
val NavigationEtaBarMinHeight = 68.dp

/**
 * Compact bottom ETA bar during active Turn-by-Turn navigation (68 dp or taller with large fonts, 2 dp pink top line):
 * - Left: remaining duration (22 sp ExtraBold) + remaining distance & arrival clock (13 sp)
 * - Right: 48 dp square red exit button ("X")
 */
@Composable
fun NavigationEtaBar(
    remainingDistanceMeters: Double,
    remainingDurationSeconds: Double,
    onExit: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
    arrivalEpochMillis: Long? = null,
) {
    val arrivalClock = arrivalEpochMillis?.let(::formatEpochClock)
        ?: formatArrivalClock(remainingDurationSeconds)
    HudPanel(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = NavigationEtaBarMinHeight),
        topAccent = true,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = formatTravelTime(remainingDurationSeconds),
                    color = HudStyle.Text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = ViceSans,
                    maxLines = 1,
                )
                Text(
                    text = "${formatDistance(remainingDistanceMeters)}  •  $arrivalClock",
                    color = HudStyle.Muted,
                    fontSize = 13.sp,
                    fontFamily = ViceSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Box(
                modifier = Modifier
                    .size(MinTouchTarget)
                    .clip(HudStyle.PanelShape)
                    .background(HudStyle.SurfaceSecondary)
                    .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
                    .clickable(role = Role.Button, onClick = onShare)
                    .semantics { contentDescription = L10n.t("Condividi arrivo previsto") },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(20.dp)) { drawShareGlyph(HudStyle.Text) }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(MinTouchTarget)
                    .clip(HudStyle.PanelShape)
                    .background(HudStyle.DangerFill)
                    .border(1.dp, HudStyle.DangerRed.copy(alpha = 0.6f), HudStyle.PanelShape)
                    .clickable(role = Role.Button, onClick = onExit)
                    .semantics { contentDescription = L10n.t("Termina navigazione") },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(18.dp)) { drawCloseGlyph(Color(0xFFFF6B6B)) }
            }
        }
    }
}

/**
 * Compact arrival card shown when within 25 m of destination.
 */
@Composable
fun ArrivedCard(
    arrived: NavigationUiState.Arrived,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HudPanel(
        modifier = modifier.fillMaxWidth(),
        topAccent = true,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = L10n.t("SEI ARRIVATO"),
                    color = HudStyle.Pink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = ViceSans,
                    letterSpacing = 1.sp,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = arrived.destination.title,
                    color = HudStyle.Text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = ViceSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (arrived.destination.subtitle.isNotBlank()) {
                    Text(
                        text = arrived.destination.subtitle,
                        color = HudStyle.Muted,
                        fontSize = 12.sp,
                        fontFamily = ViceSans,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                arrived.arrivalSideHint?.let { sideHint ->
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = sideHint,
                        color = HudStyle.Pink,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = ViceSans,
                        maxLines = 1,
                    )
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Box(
                modifier = Modifier
                    .heightIn(min = MinTouchTarget)
                    .clip(HudStyle.PanelShape)
                    .background(HudStyle.Pink)
                    .clickable(role = Role.Button, onClick = onFinish)
                    .padding(horizontal = 22.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = L10n.t("FINE"),
                    color = HudInk,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = ViceSans,
                )
            }
        }
        arrived.trip?.let { trip ->
            Spacer(modifier = Modifier.height(12.dp))
            ArrivalSummary(trip = trip)
        }
        }
    }
}

@Composable
private fun ActionSquareButton(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlightBorder: Boolean = false,
    glyph: DrawScope.(Color) -> Unit,
) {
    Box(
        modifier = modifier
            .size(MinTouchTarget)
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(
                width = if (highlightBorder) 1.5.dp else 1.dp,
                color = if (highlightBorder) HudStyle.Pink else HudStyle.SubtleBorder,
                shape = HudStyle.PanelShape,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(22.dp)) { glyph(HudStyle.Text) }
    }
}

@Composable
private fun BarGlyphButton(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    glyph: DrawScope.(Color) -> Unit,
) {
    val tint = if (selected) HudStyle.SelectedText else HudStyle.Text
    Box(
        modifier = modifier
            .size(MinTouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(6.dp)
            .clip(HudStyle.ChipShape)
            .background(if (selected) HudStyle.SelectedFill else Color.Transparent),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(18.dp)) { glyph(tint) }
    }
}

// endregion

// region Crisp Vector Glyphs

internal fun DrawScope.drawTravelModeGlyph(mode: TravelMode, color: Color) {
    when (mode) {
        TravelMode.CAR -> drawCarGlyph(color)
        TravelMode.TRANSIT -> drawTransitGlyph(color)
        TravelMode.FOOT -> drawWalkGlyph(color)
        TravelMode.BIKE -> drawBikeGlyph(color)
    }
}

private fun DrawScope.drawCarGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.09f
    val roof = Path().apply {
        moveTo(w * 0.18f, h * 0.48f)
        lineTo(w * 0.30f, h * 0.22f)
        lineTo(w * 0.68f, h * 0.22f)
        lineTo(w * 0.82f, h * 0.48f)
    }
    drawPath(roof, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawLine(color, Offset(w * 0.08f, h * 0.50f), Offset(w * 0.92f, h * 0.50f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.08f, h * 0.50f), Offset(w * 0.08f, h * 0.66f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.92f, h * 0.50f), Offset(w * 0.92f, h * 0.66f), stroke, StrokeCap.Round)
    drawCircle(color, radius = w * 0.10f, center = Offset(w * 0.27f, h * 0.78f))
    drawCircle(color, radius = w * 0.10f, center = Offset(w * 0.73f, h * 0.78f))
}

private fun DrawScope.drawTransitGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.09f
    drawRoundRect(
        color = color,
        topLeft = Offset(w * 0.20f, h * 0.10f),
        size = Size(w * 0.60f, h * 0.64f),
        cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
        style = Stroke(width = stroke),
    )
    drawLine(color, Offset(w * 0.20f, h * 0.40f), Offset(w * 0.80f, h * 0.40f), stroke, StrokeCap.Round)
    drawCircle(color, radius = w * 0.055f, center = Offset(w * 0.34f, h * 0.58f))
    drawCircle(color, radius = w * 0.055f, center = Offset(w * 0.66f, h * 0.58f))
    drawLine(color, Offset(w * 0.32f, h * 0.74f), Offset(w * 0.26f, h * 0.90f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.68f, h * 0.74f), Offset(w * 0.74f, h * 0.90f), stroke, StrokeCap.Round)
}

private fun DrawScope.drawWalkGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.11f
    val style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawCircle(color, radius = w * 0.11f, center = Offset(w * 0.54f, h * 0.16f))
    val torso = Path().apply {
        moveTo(w * 0.50f, h * 0.34f)
        lineTo(w * 0.46f, h * 0.58f)
        lineTo(w * 0.30f, h * 0.86f)
    }
    drawPath(torso, color, style = style)
    drawLine(color, Offset(w * 0.46f, h * 0.58f), Offset(w * 0.68f, h * 0.86f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.50f, h * 0.40f), Offset(w * 0.30f, h * 0.50f), stroke * 0.85f, StrokeCap.Round)
    drawLine(color, Offset(w * 0.50f, h * 0.40f), Offset(w * 0.72f, h * 0.44f), stroke * 0.85f, StrokeCap.Round)
}

private fun DrawScope.drawBikeGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.085f
    val style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawCircle(color, radius = w * 0.18f, center = Offset(w * 0.24f, h * 0.66f), style = style)
    drawCircle(color, radius = w * 0.18f, center = Offset(w * 0.76f, h * 0.66f), style = style)
    val frame = Path().apply {
        moveTo(w * 0.24f, h * 0.66f)
        lineTo(w * 0.42f, h * 0.34f)
        lineTo(w * 0.64f, h * 0.34f)
        lineTo(w * 0.76f, h * 0.66f)
    }
    drawPath(frame, color, style = style)
    drawLine(color, Offset(w * 0.42f, h * 0.34f), Offset(w * 0.54f, h * 0.66f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.64f, h * 0.34f), Offset(w * 0.54f, h * 0.66f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.36f, h * 0.26f), Offset(w * 0.48f, h * 0.26f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.64f, h * 0.34f), Offset(w * 0.72f, h * 0.24f), stroke, StrokeCap.Round)
}

internal fun DrawScope.drawSearchGlyph(color: Color) {
    val stroke = size.minDimension * 0.11f
    val radius = size.minDimension * 0.31f
    val lensCenter = Offset(size.width * 0.42f, size.height * 0.42f)
    drawCircle(color = color, radius = radius, center = lensCenter, style = Stroke(width = stroke))
    drawLine(
        color = color,
        start = lensCenter + Offset(radius * 0.72f, radius * 0.72f),
        end = Offset(size.width * 0.90f, size.height * 0.90f),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
    )
}

internal fun DrawScope.drawCloseGlyph(color: Color) {
    val stroke = size.minDimension * 0.12f
    val inset = size.minDimension * 0.20f
    drawLine(color, Offset(inset, inset), Offset(size.width - inset, size.height - inset), stroke, StrokeCap.Round)
    drawLine(color, Offset(size.width - inset, inset), Offset(inset, size.height - inset), stroke, StrokeCap.Round)
}

internal fun DrawScope.drawPencilGlyph(color: Color) {
    val w = size.width
    val h = size.height
    drawLine(color, Offset(w * 0.2f, h * 0.8f), Offset(w * 0.78f, h * 0.22f), strokeWidth = w * 0.2f)
    drawLine(color, Offset(w * 0.05f, h * 0.95f), Offset(w * 0.2f, h * 0.8f), strokeWidth = w * 0.1f)
}

internal fun DrawScope.drawBackArrowGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = size.minDimension * 0.11f
    drawLine(color, Offset(w * 0.82f, h * 0.5f), Offset(w * 0.20f, h * 0.5f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.46f, h * 0.22f), Offset(w * 0.18f, h * 0.5f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.46f, h * 0.78f), Offset(w * 0.18f, h * 0.5f), stroke, StrokeCap.Round)
}

internal fun DrawScope.drawTuneGlyph(color: Color) {
    val stroke = size.minDimension * 0.09f
    val knob = size.minDimension * 0.12f
    listOf(0.22f to 0.68f, 0.5f to 0.30f, 0.78f to 0.58f).forEach { (y, x) ->
        val rowY = size.height * y
        drawLine(color, Offset(0f, rowY), Offset(size.width, rowY), stroke, StrokeCap.Round)
        drawCircle(color = color, radius = knob, center = Offset(size.width * x, rowY))
    }
}

internal fun DrawScope.drawNavArrowGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val arrow = Path().apply {
        moveTo(w * 0.5f, h * 0.08f)
        lineTo(w * 0.88f, h * 0.88f)
        lineTo(w * 0.5f, h * 0.70f)
        lineTo(w * 0.12f, h * 0.88f)
        close()
    }
    drawPath(arrow, color)
}

internal fun DrawScope.drawPinGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.11f
    drawCircle(color, radius = w * 0.28f, center = Offset(w * 0.5f, h * 0.38f), style = Stroke(width = stroke))
    drawLine(color, Offset(w * 0.5f, h * 0.66f), Offset(w * 0.5f, h * 0.90f), stroke, StrokeCap.Round)
}

internal fun DrawScope.drawClockGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.10f
    drawCircle(color, radius = w * 0.40f, center = center, style = Stroke(width = stroke))
    drawLine(color, center, Offset(w * 0.5f, h * 0.26f), stroke, StrokeCap.Round)
    drawLine(color, center, Offset(w * 0.70f, h * 0.56f), stroke, StrokeCap.Round)
}

internal fun DrawScope.drawVoiceGlyph(mode: VoiceGuidanceMode, color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.09f
    val speaker = Path().apply {
        moveTo(w * 0.14f, h * 0.38f)
        lineTo(w * 0.32f, h * 0.38f)
        lineTo(w * 0.54f, h * 0.20f)
        lineTo(w * 0.54f, h * 0.80f)
        lineTo(w * 0.32f, h * 0.62f)
        lineTo(w * 0.14f, h * 0.62f)
        close()
    }
    drawPath(speaker, if (mode == VoiceGuidanceMode.MUTED) color.copy(alpha = 0.5f) else color)

    when (mode) {
        VoiceGuidanceMode.FULL_VOICE -> {
            drawLine(color, Offset(w * 0.68f, h * 0.36f), Offset(w * 0.76f, h * 0.50f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.76f, h * 0.50f), Offset(w * 0.68f, h * 0.64f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.80f, h * 0.26f), Offset(w * 0.90f, h * 0.50f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.90f, h * 0.50f), Offset(w * 0.80f, h * 0.74f), stroke, StrokeCap.Round)
        }
        VoiceGuidanceMode.ALERTS_ONLY -> {
            drawCircle(HudStyle.Pink, radius = w * 0.11f, center = Offset(w * 0.78f, h * 0.50f))
        }
        VoiceGuidanceMode.MUTED -> {
            drawLine(HudStyle.DangerRed, Offset(w * 0.64f, h * 0.34f), Offset(w * 0.90f, h * 0.66f), stroke, StrokeCap.Round)
            drawLine(HudStyle.DangerRed, Offset(w * 0.90f, h * 0.34f), Offset(w * 0.64f, h * 0.66f), stroke, StrokeCap.Round)
        }
    }
}

internal fun DrawScope.drawOverviewGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.09f
    // Two route waypoints connected by an S-curve
    drawCircle(color, radius = w * 0.11f, center = Offset(w * 0.24f, h * 0.76f))
    drawCircle(HudStyle.Pink, radius = w * 0.11f, center = Offset(w * 0.76f, h * 0.24f))
    val routePath = Path().apply {
        moveTo(w * 0.24f, h * 0.76f)
        lineTo(w * 0.24f, h * 0.44f)
        lineTo(w * 0.76f, h * 0.56f)
        lineTo(w * 0.76f, h * 0.24f)
    }
    drawPath(routePath, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

internal fun DrawScope.drawMicGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.10f
    drawRoundRect(
        color = color,
        topLeft = Offset(w * 0.36f, h * 0.08f),
        size = Size(w * 0.28f, h * 0.48f),
        cornerRadius = CornerRadius(w * 0.14f),
        style = Stroke(width = stroke),
    )
    drawArc(
        color = color,
        startAngle = 0f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(w * 0.22f, h * 0.18f),
        size = Size(w * 0.56f, h * 0.54f),
        style = Stroke(width = stroke, cap = StrokeCap.Round),
    )
    drawLine(color, Offset(w * 0.5f, h * 0.74f), Offset(w * 0.5f, h * 0.90f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.32f, h * 0.90f), Offset(w * 0.68f, h * 0.90f), stroke, StrokeCap.Round)
}

internal fun DrawScope.drawShareGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.10f
    drawLine(color, Offset(w * 0.5f, h * 0.66f), Offset(w * 0.5f, h * 0.14f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.28f, h * 0.36f), Offset(w * 0.5f, h * 0.14f), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.72f, h * 0.36f), Offset(w * 0.5f, h * 0.14f), stroke, StrokeCap.Round)
    val tray = Path().apply {
        moveTo(w * 0.16f, h * 0.54f)
        lineTo(w * 0.16f, h * 0.86f)
        lineTo(w * 0.84f, h * 0.86f)
        lineTo(w * 0.84f, h * 0.54f)
    }
    drawPath(tray, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

internal fun DrawScope.drawLayersGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.10f
    val top = Path().apply {
        moveTo(w * 0.50f, h * 0.14f)
        lineTo(w * 0.90f, h * 0.36f)
        lineTo(w * 0.50f, h * 0.58f)
        lineTo(w * 0.10f, h * 0.36f)
        close()
    }
    drawPath(top, color, style = Stroke(width = stroke, join = StrokeJoin.Round))
    val mid = Path().apply {
        moveTo(w * 0.10f, h * 0.55f)
        lineTo(w * 0.50f, h * 0.77f)
        lineTo(w * 0.90f, h * 0.55f)
    }
    drawPath(mid, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    val bot = Path().apply {
        moveTo(w * 0.10f, h * 0.72f)
        lineTo(w * 0.50f, h * 0.92f)
        lineTo(w * 0.90f, h * 0.72f)
    }
    drawPath(bot, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

internal fun DrawScope.drawCategoryGlyph(category: QuickSearchCategory, color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.11f
    when (category) {
        QuickSearchCategory.FUEL -> {
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.18f, h * 0.16f),
                size = Size(w * 0.46f, h * 0.68f),
                cornerRadius = CornerRadius(w * 0.08f),
                style = Stroke(width = stroke),
            )
            drawLine(color, Offset(w * 0.64f, h * 0.34f), Offset(w * 0.84f, h * 0.48f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.84f, h * 0.48f), Offset(w * 0.84f, h * 0.76f), stroke, StrokeCap.Round)
        }
        QuickSearchCategory.PARKING -> {
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.14f, h * 0.14f),
                size = Size(w * 0.72f, h * 0.72f),
                cornerRadius = CornerRadius(w * 0.12f),
                style = Stroke(width = stroke),
            )
            drawLine(color, Offset(w * 0.40f, h * 0.72f), Offset(w * 0.40f, h * 0.28f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.40f, h * 0.28f), Offset(w * 0.62f, h * 0.28f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.62f, h * 0.28f), Offset(w * 0.62f, h * 0.50f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.62f, h * 0.50f), Offset(w * 0.40f, h * 0.50f), stroke, StrokeCap.Round)
        }
        QuickSearchCategory.FOOD -> {
            drawLine(color, Offset(w * 0.32f, h * 0.16f), Offset(w * 0.32f, h * 0.84f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.22f, h * 0.16f), Offset(w * 0.22f, h * 0.42f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.42f, h * 0.16f), Offset(w * 0.42f, h * 0.42f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.70f, h * 0.16f), Offset(w * 0.70f, h * 0.84f), stroke, StrokeCap.Round)
        }
        QuickSearchCategory.CAFE -> {
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.18f, h * 0.34f),
                size = Size(w * 0.50f, h * 0.44f),
                cornerRadius = CornerRadius(w * 0.10f),
                style = Stroke(width = stroke),
            )
            drawCircle(color, radius = w * 0.12f, center = Offset(w * 0.76f, h * 0.54f), style = Stroke(width = stroke))
        }
        QuickSearchCategory.REPAIR -> {
            drawLine(color, Offset(w * 0.24f, h * 0.76f), Offset(w * 0.72f, h * 0.28f), stroke * 1.2f, StrokeCap.Round)
            drawCircle(color, radius = w * 0.16f, center = Offset(w * 0.74f, h * 0.26f), style = Stroke(width = stroke))
        }
    }
}

// endregion
