package eu.kanade.presentation.track

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.track.components.TrackLogoIcon
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.core.TrackerId
import eu.kanade.tachiyomi.ui.manga.track.TrackItem
import eu.kanade.tachiyomi.util.lang.toLocalDate
import mihon.app.di.globalAppGraph
import tachiyomi.domain.track.service.TrackerProgressSync
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import java.time.format.DateTimeFormatter
import kotlin.math.abs

@Composable
internal fun TrackInfoItem(
    title: String,
    tracker: Tracker,
    accountLabel: String? = null,
    status: StringResource?,
    onStatusClick: () -> Unit,
    chapters: String,
    onChaptersClick: () -> Unit,
    score: String?,
    onScoreClick: (() -> Unit)?,
    startDate: String?,
    onStartDateClick: (() -> Unit)?,
    endDate: String?,
    onEndDateClick: (() -> Unit)?,
    onNewSearch: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onRemoved: () -> Unit,
    onCopyLink: () -> Unit,
    private: Boolean,
    onTogglePrivate: (() -> Unit)?,
    isMismatched: Boolean = false,
    // KMK --> refresh-failure badge (e.g. a 404 remote entry)
    hasError: Boolean = false,
    // KMK <--
) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BadgedBox(
                badge = {
                    // KMK --> refresh failure outranks the private badge; legend explains it
                    if (hasError) {
                        Badge(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                            modifier = Modifier.absoluteOffset(x = (-5).dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = stringResource(
                                    KMR.strings.track_sync_error_a11y,
                                    tracker.name,
                                ),
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    } else if (private) {
                        // KMK <--
                        Badge(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.absoluteOffset(x = (-5).dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.VisibilityOff,
                                contentDescription = stringResource(MR.strings.tracked_privately),
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                },
            ) {
                TrackLogoIcon(
                    tracker = tracker,
                    onClick = onOpenInBrowser,
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp, end = 4.dp),
            ) {
                Text(
                    text = title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!accountLabel.isNullOrBlank()) {
                    Text(
                        text = accountLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            VerticalDivider()
            TrackInfoItemMenu(
                onOpenInBrowser = onOpenInBrowser,
                onRemoved = onRemoved,
                onCopyLink = onCopyLink,
                onChangeEntry = onNewSearch.takeIf { tracker !is EnhancedTracker },
                private = private,
                onTogglePrivate = onTogglePrivate,
            )
        }

        Box(
            modifier = Modifier
                .padding(top = 8.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(
                    when {
                        isMismatched -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                )
                .padding(6.dp)
                .clip(RoundedCornerShape(6.dp)),
        ) {
            Column {
                Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                    TrackDetailsItem(
                        modifier = Modifier.weight(1f),
                        text = status?.let { stringResource(it) } ?: "",
                        onClick = onStatusClick,
                    )
                    VerticalDivider()
                    TrackDetailsItem(
                        modifier = Modifier.weight(1f),
                        text = chapters,
                        onClick = onChaptersClick,
                    )
                    if (onScoreClick != null) {
                        VerticalDivider()
                        TrackDetailsItem(
                            modifier = Modifier.weight(1f),
                            text = score,
                            placeholder = stringResource(MR.strings.score),
                            onClick = onScoreClick,
                        )
                    }
                }

                if (onStartDateClick != null && onEndDateClick != null) {
                    HorizontalDivider()
                    Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                        TrackDetailsItem(
                            modifier = Modifier.weight(1F),
                            text = startDate,
                            placeholder = stringResource(MR.strings.track_started_reading_date),
                            onClick = onStartDateClick,
                        )
                        VerticalDivider()
                        TrackDetailsItem(
                            modifier = Modifier.weight(1F),
                            text = endDate,
                            placeholder = stringResource(MR.strings.track_finished_reading_date),
                            onClick = onEndDateClick,
                        )
                    }
                }
            }
        }
    }
}

private const val UNSET_TEXT_ALPHA = 0.5F

@Composable
internal fun TrackDetailsItem(
    text: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
) {
    Box(
        modifier = modifier
            // KMK --> no full-height stretch so short dialog content shrink-fits
            .clickable(onClick = onClick)
            // KMK <--
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text ?: placeholder,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (text == null) UNSET_TEXT_ALPHA else 1f),
        )
    }
}

@Composable
internal fun TrackInfoItemMenu(
    onOpenInBrowser: () -> Unit,
    onRemoved: () -> Unit,
    onCopyLink: () -> Unit,
    onChangeEntry: (() -> Unit)?,
    private: Boolean,
    onTogglePrivate: (() -> Unit)?,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.wrapContentSize(Alignment.TopStart)) {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(MR.strings.label_more),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.action_open_in_browser)) },
                onClick = {
                    onOpenInBrowser()
                    expanded = false
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.action_copy_link)) },
                onClick = {
                    onCopyLink()
                    expanded = false
                },
            )
            if (onChangeEntry != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(KMR.strings.track_change_entry)) },
                    onClick = {
                        onChangeEntry()
                        expanded = false
                    },
                )
            }
            if (onTogglePrivate != null) {
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (private) {
                                    MR.strings.action_toggle_private_off
                                } else {
                                    MR.strings.action_toggle_private_on
                                },
                            ),
                        )
                    },
                    onClick = {
                        onTogglePrivate()
                        expanded = false
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.action_remove)) },
                onClick = {
                    onRemoved()
                    expanded = false
                },
            )
        }
    }
}

@Composable
internal fun UnifiedTrackerCard(
    trackItems: List<TrackItem>,
    seriesTitle: String,
    dateFormat: DateTimeFormatter,
    onStatusClick: (TrackItem) -> Unit,
    onChapterClick: (TrackItem) -> Unit,
    onScoreClick: (TrackItem) -> Unit,
    onStartDateEdit: (TrackItem) -> Unit,
    onEndDateEdit: (TrackItem) -> Unit,
    // KMK --> needed so untracked icons in the card can bind a 3rd+ tracker
    onNewSearch: (TrackItem) -> Unit,
    // KMK <--
    onRemoved: (TrackItem) -> Unit,
    onOpenInBrowser: (TrackItem) -> Unit,
    onCopyLink: (TrackItem) -> Unit,
    // KMK --> bulk removal goes through one confirmation; error keys badge failed refreshes
    onRemoveAll: (List<TrackItem>) -> Unit = {},
    onTogglePrivate: (TrackItem) -> Unit = {},
    onStepChapter: (Int) -> Unit = {},
    onManageServices: () -> Unit = {},
    errorTrackKeys: Set<Pair<Long, String>> = emptySet(),
    defaultAniListAccountId: String = "",
    // KMK <--
) {
    val domainTracksForSync = remember(trackItems) { trackItems.mapNotNull { it.track } }
    val preferredId = remember(domainTracksForSync) {
        try {
            val prefs = globalAppGraph.trackPreferences
            val mangaId = domainTracksForSync.firstOrNull()?.mangaId ?: 0L
            if (mangaId != 0L) prefs.getPreferredTrackerForManga(mangaId) else null
        } catch (_: Exception) {
            null
        }
    }
    val preferredAccountId = remember(preferredId, defaultAniListAccountId) {
        if (preferredId == TrackerId.ANILIST) defaultAniListAccountId else null
    }
    val resolved = remember(domainTracksForSync, preferredId, preferredAccountId) {
        TrackerProgressSync.resolvePreferredTrack(domainTracksForSync, preferredId, preferredAccountId)
    }
    val defaultPrimary = remember(trackItems, resolved) {
        resolved?.let { r ->
            trackItems.find { it.track?.trackerId == r.trackerId && it.track.accountId == r.accountId }
                ?: trackItems.find { it.track?.trackerId == r.trackerId }
        } ?: trackItems.firstOrNull { it.track != null } ?: trackItems.firstOrNull()
    } ?: return

    var selectedKey by remember(defaultPrimary) {
        mutableStateOf(defaultPrimary.tracker.id to defaultPrimary.accountId)
    }
    val activeItem = remember(trackItems, selectedKey, defaultPrimary) {
        trackItems.find {
            it.track != null && it.tracker.id == selectedKey.first && it.accountId == selectedKey.second
        } ?: defaultPrimary
    }
    val displayTrack = activeItem.track
    val displayTracker = activeItem.tracker
    val isMismatched = remember(domainTracksForSync, preferredId, preferredAccountId) {
        TrackerProgressSync.shouldHighlightMismatch(domainTracksForSync, preferredId, preferredAccountId)
    }
    val statusText = displayTrack?.let { displayTracker.getStatus(it.status)?.let { res -> stringResource(res) } }
        ?: stringResource(MR.strings.reading)
    val supportsScore = displayTrack?.let { displayTracker.getScoreList(it).isNotEmpty() }
        ?: displayTracker.getScoreList().isNotEmpty()
    val supportsReadingDates = displayTracker.supportsReadingDates
    val supportsPrivate = displayTracker.supportsPrivateTracking
    val scoreText = displayTrack
        ?.takeIf { it.score != 0.0 }
        ?.let { displayTracker.displayScore(it) }
        ?.takeIf { it.isNotBlank() }
    val showScoreGlyph = scoreText != null && !scoreText.contains('★')
    val chaptersRead = displayTrack?.lastChapterRead?.toInt() ?: 0
    val totalChapters = displayTrack?.totalChapters ?: 0
    val chaptersText = if (totalChapters > 0) {
        "$chaptersRead/$totalChapters"
    } else if (chaptersRead > 0) {
        "$chaptersRead"
    } else {
        "0"
    }
    val startDate = displayTrack?.startDate?.takeIf { it != 0L }?.let { dateFormat.format(it.toLocalDate()) }
    val finishDate = displayTrack?.finishDate?.takeIf { it != 0L }?.let { dateFormat.format(it.toLocalDate()) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            // KMK --> denser card to shorten the tracker menu
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (seriesTitle.isNotBlank() || !activeItem.accountLabel.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 6.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = seriesTitle.ifBlank { activeItem.track?.title.orEmpty() },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    val chipText = if (!activeItem.accountLabel.isNullOrBlank()) {
                        stringResource(
                            KMR.strings.track_unified_account_chip,
                            activeItem.tracker.name,
                            activeItem.accountLabel,
                        )
                    } else {
                        activeItem.tracker.name
                    }
                    Text(
                        text = chipText,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
        // KMK --> wrapping tiles (per-(trackerId, accountId) badges; tap bound tile to focus it)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                trackItems.forEach { item ->
                    val itemTrack = item.track
                    val itemKey = item.tracker.id to item.accountId
                    val isFocused = itemTrack != null && itemKey == (activeItem.tracker.id to activeItem.accountId)
                    val isUnsynced = itemTrack != null && resolved != null &&
                        abs(itemTrack.lastChapterRead - resolved.lastChapterRead) > 0.01
                    val isErrored = itemKey in errorTrackKeys
                    BadgedBox(
                        badge = {
                            if (isErrored) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Warning,
                                        contentDescription = stringResource(
                                            KMR.strings.track_sync_error_a11y,
                                            item.accountLabel ?: item.tracker.name,
                                        ),
                                        modifier = Modifier.size(12.dp),
                                    )
                                }
                            } else if (isUnsynced) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Sync,
                                        contentDescription = stringResource(
                                            KMR.strings.track_unsynced_a11y,
                                            item.accountLabel ?: item.tracker.name,
                                        ),
                                        modifier = Modifier.size(12.dp),
                                    )
                                }
                            } else if (itemTrack?.private == true) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.VisibilityOff,
                                        contentDescription = stringResource(MR.strings.tracked_privately),
                                        modifier = Modifier.size(12.dp),
                                    )
                                }
                            }
                        },
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.widthIn(max = 56.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .then(
                                        if (isFocused) {
                                            Modifier.border(
                                                width = 2.dp,
                                                color = MaterialTheme.colorScheme.primary,
                                                shape = RoundedCornerShape(12.dp),
                                            )
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                TrackLogoIcon(
                                    tracker = item.tracker,
                                    size = 40.dp,
                                    onClick = {
                                        if (itemTrack != null) {
                                            selectedKey = itemKey
                                        } else {
                                            onNewSearch(item)
                                        }
                                    },
                                )
                            }
                            if (!item.accountLabel.isNullOrBlank()) {
                                Text(
                                    text = item.accountLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isFocused) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }
            }
            TrackInfoItemMenu(
                onOpenInBrowser = { onOpenInBrowser(activeItem) },
                onRemoved = { onRemoved(activeItem) },
                onCopyLink = { onCopyLink(activeItem) },
                onChangeEntry = ({ onNewSearch(activeItem) }).takeIf { displayTracker !is EnhancedTracker },
                private = displayTrack?.private == true,
                onTogglePrivate = { onTogglePrivate(activeItem) }
                    .takeIf { supportsPrivate },
            )
        }
        // KMK <--
        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .fillMaxWidth(),
            color = if (isMismatched) MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(12.dp),
        ) {
            Column {
                Row(
                    modifier = Modifier.height(IntrinsicSize.Min),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onStatusClick(activeItem) }
                            .padding(8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = statusText, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (supportsScore) {
                        VerticalDivider()
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onScoreClick(activeItem) }
                                .padding(8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (scoreText == null) {
                                Text(
                                    text = stringResource(MR.strings.score),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = UNSET_TEXT_ALPHA),
                                )
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(text = scoreText, style = MaterialTheme.typography.bodyMedium)
                                    if (showScoreGlyph) {
                                        Text(
                                            text = "★",
                                            color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
                Row(
                    modifier = Modifier.height(IntrinsicSize.Min),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(0.15f)
                            .clickable { onStepChapter(-1) }
                            .padding(8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = "−", style = MaterialTheme.typography.titleMedium)
                    }
                    VerticalDivider()
                    Box(
                        modifier = Modifier
                            .weight(0.7f)
                            .clickable { onChapterClick(activeItem) }
                            .padding(8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = chaptersText, style = MaterialTheme.typography.bodyMedium)
                    }
                    VerticalDivider()
                    Box(
                        modifier = Modifier
                            .weight(0.15f)
                            .clickable { onStepChapter(1) }
                            .padding(8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = "+", style = MaterialTheme.typography.titleMedium)
                    }
                }
                if (supportsReadingDates) {
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.height(IntrinsicSize.Min),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onStartDateEdit(activeItem) }
                                .padding(8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = startDate ?: stringResource(MR.strings.track_started_reading_date),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (startDate == null) UNSET_TEXT_ALPHA else 1f),
                            )
                        }
                        VerticalDivider()
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onEndDateEdit(activeItem) }
                                .padding(8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = finishDate ?: stringResource(MR.strings.track_finished_reading_date),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (finishDate == null) UNSET_TEXT_ALPHA else 1f),
                            )
                        }
                    }
                }
            }
        }
        // KMK -->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onManageServices) {
                Text(text = stringResource(KMR.strings.track_accounts_button))
            }
            TextButton(onClick = { onRemoveAll(trackItems.filter { it.track != null }) }) {
                Text(
                    text = stringResource(KMR.strings.track_remove_all_trackers),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        // KMK <--
    }
}
