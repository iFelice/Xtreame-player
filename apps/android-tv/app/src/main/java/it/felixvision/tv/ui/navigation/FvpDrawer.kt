package it.felixvision.tv.ui.navigation

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.DenseListItem
import androidx.tv.material3.DrawerState
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.NavigationDrawer
import androidx.tv.material3.NavigationDrawerItemDefaults
import androidx.tv.material3.Text
import androidx.tv.material3.rememberDrawerState
import it.felixvision.tv.R
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.components.UpdateBadge
import it.felixvision.tv.ui.theme.FvpColors
import it.felixvision.tv.ui.theme.drawerClockTop
import it.felixvision.tv.ui.theme.drawerItemHeight
import it.felixvision.tv.ui.theme.drawerVerticalPadding
import kotlinx.coroutines.flow.first

/** Tag di test del pallino di aggiornamento sull'icona Impostazioni. */
const val DRAWER_UPDATE_BADGE_ICON_TAG = "drawer_update_badge_icon"

/** Fotogrammi di attesa del contenuto quando il drawer sta chiudendo. */
private const val CONTENT_FOCUS_REQUEST_ATTEMPTS = 10

enum class DrawerSection(
    val label: String,
    @DrawableRes val iconRes: Int,
    val activeColor: Color,
) {
    Novita("Novità", R.drawable.ic_nav_sparkles, FvpColors.NovitaActive),
    Preferiti("Preferiti", R.drawable.ic_nav_star, FvpColors.PreferitiActive),
    Live("Live", R.drawable.ic_nav_tv, FvpColors.LiveActive),
    Film("Film", R.drawable.ic_nav_film, FvpColors.FilmActive),
    Serie("Serie", R.drawable.ic_nav_library, FvpColors.SerieActive),
    GuidaTv("Guida TV", R.drawable.ic_nav_tv_guide, FvpColors.ContinuaActive),
    // Archivio WebDAV: compare fra "Riprendi" (le voci del menu sono quelle di
    // sempre) e "Cerca", e solo se esiste almeno un archivio abilitato
    // ([it.felixvision.tv.ui.main.visibleDrawerSections]).
    Archivio("Archivio", R.drawable.ic_nav_archive, FvpColors.ArchivioActive),
    Cerca("Cerca", R.drawable.ic_nav_search, FvpColors.CercaActive),
    Impostazioni("Impostazioni", R.drawable.ic_nav_settings, FvpColors.ImpostazioniActive),
}

class DrawerFocusHandle {
    var requestFocus: () -> Unit = {}
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun FvpNavigationDrawer(
    selected: DrawerSection,
    onSelect: (DrawerSection) -> Unit,
    scale: UiScale,
    modifier: Modifier = Modifier,
    /**
     * Voci mostrate nel menu, nell'ordine dato. L'Archivio compare solo con
     * almeno un archivio abilitato: senza, la voce non esiste e il telecomando
     * non la incontra mai.
     */
    sections: List<DrawerSection> = DrawerSection.entries,
    drawerState: DrawerState = rememberDrawerState(initialValue = DrawerValue.Closed),
    contentFocusRequester: FocusRequester = remember { FocusRequester() },
    drawerFocusHandle: DrawerFocusHandle? = null,
    updateAvailable: Boolean = false,
    content: @Composable () -> Unit,
) {
    val itemFocusRequesters = remember { DrawerSection.entries.associateWith { FocusRequester() } }
    var pendingContentFocus by remember { mutableStateOf(false) }

    val textMeasurer = rememberTextMeasurer(cacheSize = DrawerSection.entries.size * 2)
    val density = LocalDensity.current
    val labelStyle = MaterialTheme.typography.titleMedium
    // Measure every label in both displayed weights: selecting an item must not resize the menu.
    val labelWidthPx = sections.maxOf { section ->
        listOf(FontWeight.Medium, FontWeight.Bold).maxOf { weight ->
            textMeasurer.measure(
                text = section.label,
                style = labelStyle.copy(fontWeight = weight),
                softWrap = false,
                maxLines = 1,
            ).size.width
        }
    }
    // ListItem reserves 16dp on each side and 8dp after its leading slot internally.
    // Scale the open layout without going below those Material minimums; no fixed pixel sizes.
    val openInset = scale.dp(16f).coerceAtLeast(16.dp)
    val extraInset = openInset - 16.dp
    val openIconSlot = scale.dp(24f).coerceAtLeast(ListItemDefaults.IconSize)
    val openGap = scale.dp(8f).coerceAtLeast(8.dp)
    val expandedItemWidth = with(density) {
        // Match each layout element's density rounding so even the bold longest label fits.
        (16.dp.roundToPx() * 2 + extraInset.roundToPx() * 2 +
            openIconSlot.roundToPx() + 8.dp.roundToPx() +
            (openGap - 8.dp).roundToPx() + labelWidthPx).toDp()
    }

    LaunchedEffect(selected) {
        drawerFocusHandle?.requestFocus = {
            itemFocusRequesters[selected]?.requestFocus()
        }
    }

    LaunchedEffect(drawerState.currentValue, selected) {
        if (drawerState.currentValue == DrawerValue.Open) {
            itemFocusRequesters[selected]?.requestFocus()
        }
    }

    LaunchedEffect(selected, pendingContentFocus) {
        if (pendingContentFocus) {
            // Attendi che l'animazione abbia chiuso davvero il drawer: una
            // singola richiesta anticipata può lasciare il focus sulla voce Live.
            snapshotFlow { drawerState.currentValue }
                .first { value -> value == DrawerValue.Closed }

            // Le liste lazy possono comporre la prima riga nel fotogramma
            // successivo alla chiusura; riprova finché il requester è pronto.
            var focused = false
            var attempt = 0
            while (!focused && attempt < CONTENT_FOCUS_REQUEST_ATTEMPTS) {
                withFrameNanos { }
                focused = runCatching { contentFocusRequester.requestFocus() }
                    .getOrDefault(false)
                attempt++
            }
            pendingContentFocus = false
        }
    }

    NavigationDrawer(
        drawerState = drawerState,
        modifier = modifier,
        drawerContent = { drawerValue ->
            val expanded = drawerValue == DrawerValue.Open
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    // Fondo a vetro: il menu lascia trasparire gli aloni dello
                    // sfondo dei contenuti, chiuso come aperto.
                    //
                    // La grafica delle voci è quella della colonna delle
                    // categorie Live: **un solo piano** con sopra voci piatte,
                    // nessun contorno a riposo, il bordo verde solo quando la
                    // voce ha il focus. Prima ogni voce aveva un riquadro
                    // bianco al 10% sempre visibile: con otto voci impilate
                    // erano otto cornici che rubavano il segno del focus.
                    .background(FvpColors.GlassBackground)
                    .padding(vertical = scale.drawerVerticalPadding, horizontal = scale.dp(8f))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(scale.dp(4f)),
                ) {
                    sections.forEach { section ->
                        val isSelected = section == selected
                        // Pallino di aggiornamento disponibile solo su Impostazioni:
                        // è disegno puro, non è focalizzabile e sta dentro la voce,
                        // quindi non cambia la larghezza calcolata del menu.
                        val showUpdateBadge = updateAvailable && section == DrawerSection.Impostazioni
                        // NavigationDrawerItem forces its own width internally. Keep its ListItem
                        // primitive (and closed dimensions), but let the open width fit the labels.
                        // Voce compatta: altezza ridotta dal ListItem denso.
                        DenseListItem(
                            selected = isSelected,
                            onClick = {
                                onSelect(section)
                                drawerState.setValue(DrawerValue.Closed)
                                pendingContentFocus = true
                            },
                            leadingContent = {
                                // L'icona va centrata nel riquadro della voce: a menu
                                // chiuso il riquadro è IconSize per l'altezza della voce
                                // densa, a menu aperto lo slot cresce con la scala.
                                Box(
                                    modifier = if (expanded) {
                                        Modifier.padding(start = extraInset, end = openGap - 8.dp)
                                            .size(openIconSlot)
                                    } else {
                                        Modifier.size(NavigationDrawerItemDefaults.IconSize)
                                    },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = painterResource(id = section.iconRes),
                                        contentDescription = section.label,
                                        tint = if (isSelected) section.activeColor else FvpColors.Inactive,
                                        modifier = Modifier.size(scale.dp(20f))
                                    )
                                    if (showUpdateBadge) {
                                        // In alto a destra dell'icona, a menu chiuso
                                        // come a menu aperto.
                                        UpdateBadge(
                                            scale = scale,
                                            tag = DRAWER_UPDATE_BADGE_ICON_TAG,
                                            modifier = Modifier.align(Alignment.TopEnd),
                                        )
                                    }
                                }
                            },
                            headlineContent = {
                                if (expanded) {
                                    // Il pallino di aggiornamento sta solo sull'icona:
                                    // l'etichetta resta il solo testo della voce.
                                    // Il colore della sezione resta sull'icona: sulla
                                    // colonna Live l'etichetta della voce scelta è
                                    // primaria, non colorata.
                                    Text(
                                        text = section.label,
                                        style = labelStyle,
                                        color = if (isSelected) FvpColors.TextPrimary else FvpColors.TextSecondary,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(end = extraInset),
                                    )
                                }
                            },
                            modifier = Modifier
                                .width(if (expanded) expandedItemWidth else NavigationDrawerItemDefaults.CollapsedDrawerItemWidth)
                                .heightIn(min = scale.drawerItemHeight)
                                .focusRequester(itemFocusRequesters.getValue(section))
                                .onKeyEvent { event ->
                                    if (event.key == Key.DirectionRight) {
                                        onSelect(section)
                                        drawerState.setValue(DrawerValue.Closed)
                                        pendingContentFocus = true
                                        true
                                    } else false
                                }
                                .testTag("drawer_${section.name}"),
                            colors = ListItemDefaults.colors(
                                // Il riquadro dell'icona è a vetro sia compatto sia
                                // esteso: la voce selezionata e quella a fuoco hanno
                                // lo stesso fondo traslucido degli altri riquadri.
                                selectedContainerColor = FvpColors.GlassSurface,
                                selectedContentColor = if (isSelected) section.activeColor else FvpColors.TextPrimary,
                                focusedContainerColor = FvpColors.GlassSurface,
                                focusedContentColor = FvpColors.TextPrimary,
                                containerColor = Color.Transparent,
                                contentColor = FvpColors.Inactive,
                            ),
                            // Nessun bordo a riposo (era un riquadro bianco al 10%
                            // su tutte e otto le voci): il contorno verde da 2 dp è
                            // solo il segno del focus, come nella colonna Live.
                            border = ListItemDefaults.border(
                                focusedBorder = Border(BorderStroke(2.dp, FvpColors.GreenFocus)),
                            ),
                            scale = ListItemDefaults.scale(focusedScale = 1.04f),
                            shape = ListItemDefaults.shape(shape = RoundedCornerShape(scale.dp(8f))),
                        )
                    }
                }

                // Ora sotto l'ultima voce (Impostazioni), e data breve a menu
                // aperto. A menu chiuso resta centrata sotto l'icona: la
                // larghezza è quella della voce, il testo non è focalizzabile.
                Box(
                    modifier = Modifier.width(
                        if (expanded) expandedItemWidth else NavigationDrawerItemDefaults.CollapsedDrawerItemWidth
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    DrawerClock(
                        scale = scale,
                        expanded = expanded,
                        modifier = Modifier.padding(top = scale.drawerClockTop),
                    )
                }
            }
        },
        content = content
    )
}
