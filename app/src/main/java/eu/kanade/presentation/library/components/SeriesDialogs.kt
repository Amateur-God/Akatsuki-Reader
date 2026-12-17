package eu.kanade.presentation.library.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.tachiyomi.ui.library.LibraryDisplayEntry
import eu.kanade.tachiyomi.ui.library.LibraryItem
import eu.kanade.tachiyomi.ui.library.SeriesFolderPolicy
import exh.util.isLewd
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.domain.series.model.SeriesGroupWithMembers
import tachiyomi.domain.series.repository.SeriesGroupRepository
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.LocalCensorEnabled
import tachiyomi.domain.manga.model.MangaCover as MangaCoverModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GroupIntoSeriesDialog(
    mangaIds: List<Long>,
    existingSeries: ImmutableList<SeriesGroupWithMembers>,
    onDismissRequest: () -> Unit,
    onConfirm: (name: String) -> Unit,
) {
    var seriesName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(KMR.strings.action_group_into_series)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                OutlinedTextField(
                    value = seriesName,
                    onValueChange = { seriesName = it },
                    label = { Text(text = stringResource(KMR.strings.series_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (existingSeries.isNotEmpty()) {
                    Text(
                        text = stringResource(KMR.strings.series_add_to_existing),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                    ) {
                        existingSeries.forEach { entry ->
                            val selected = seriesName.trim().equals(entry.group.name, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                onClick = { seriesName = entry.group.name },
                                label = {
                                    Text(
                                        text = entry.group.name,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Folder,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
        confirmButton = {
            TextButton(
                enabled = seriesName.isNotBlank() && mangaIds.isNotEmpty(),
                onClick = {
                    val trimmed = seriesName.trim()
                    if (trimmed.isNotEmpty()) {
                        onDismissRequest()
                        onConfirm(trimmed)
                    }
                },
            ) {
                Text(text = stringResource(MR.strings.action_ok))
            }
        },
    )
}

@Composable
fun SeriesFolderActionsDialog(
    folder: LibraryDisplayEntry.SeriesFolder,
    onDismissRequest: () -> Unit,
    onOpenSeries: () -> Unit,
    onSelectAll: () -> Unit,
    onUpdateSeries: () -> Unit,
    onDownloadUnread: () -> Unit,
    onRename: () -> Unit,
    onChangeCover: () -> Unit,
    onReorder: () -> Unit,
    onAddRemoveTitles: () -> Unit,
    onDisband: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Column {
                Text(
                    text = folder.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = pluralStringResource(
                        KMR.plurals.series_title_count,
                        folder.memberCount,
                        folder.memberCount,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                SeriesDialogActionRow(
                    icon = Icons.Outlined.FolderOpen,
                    label = stringResource(KMR.strings.action_open_series),
                    onClick = {
                        onDismissRequest()
                        onOpenSeries()
                    },
                )
                SeriesDialogActionRow(
                    icon = Icons.Outlined.CheckCircleOutline,
                    label = stringResource(MR.strings.action_select_all),
                    onClick = {
                        onDismissRequest()
                        onSelectAll()
                    },
                )
                SeriesDialogActionRow(
                    icon = Icons.Outlined.Refresh,
                    label = stringResource(KMR.strings.action_update_series),
                    onClick = {
                        onDismissRequest()
                        onUpdateSeries()
                    },
                )
                if (folder.totalUnreadCount > 0L) {
                    SeriesDialogActionRow(
                        icon = Icons.Outlined.Download,
                        label = stringResource(KMR.strings.action_download_series_unread),
                        onClick = {
                            onDismissRequest()
                            onDownloadUnread()
                        },
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = MaterialTheme.padding.extraSmall))
                SeriesDialogActionRow(
                    icon = Icons.Outlined.Edit,
                    label = stringResource(KMR.strings.action_rename_series),
                    onClick = {
                        onDismissRequest()
                        onRename()
                    },
                )
                SeriesDialogActionRow(
                    icon = Icons.Outlined.Image,
                    label = stringResource(KMR.strings.action_change_series_cover),
                    onClick = {
                        onDismissRequest()
                        onChangeCover()
                    },
                )
                if (folder.memberCount > 1) {
                    SeriesDialogActionRow(
                        icon = Icons.Outlined.SwapVert,
                        label = stringResource(KMR.strings.action_reorder_series),
                        onClick = {
                            onDismissRequest()
                            onReorder()
                        },
                    )
                }
                SeriesDialogActionRow(
                    icon = Icons.Outlined.PlaylistAdd,
                    label = stringResource(KMR.strings.action_add_titles_to_series),
                    onClick = {
                        onDismissRequest()
                        onAddRemoveTitles()
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = MaterialTheme.padding.extraSmall))
                SeriesDialogActionRow(
                    icon = Icons.Outlined.DeleteOutline,
                    label = stringResource(KMR.strings.action_disband_series),
                    tint = MaterialTheme.colorScheme.error,
                    onClick = {
                        onDismissRequest()
                        onDisband()
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
    )
}

@Composable
private fun SeriesDialogActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
        )
        Spacer(modifier = Modifier.width(MaterialTheme.padding.medium))
        Text(
            text = label,
            color = tint,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
fun RenameSeriesDialog(
    currentName: String,
    onDismissRequest: () -> Unit,
    onRename: suspend (newName: String) -> SeriesGroupRepository.RenameResult,
) {
    var newName by remember(currentName) { mutableStateOf(currentName) }
    var duplicateError by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(KMR.strings.action_rename_series)) },
        text = {
            OutlinedTextField(
                value = newName,
                onValueChange = {
                    newName = it
                    duplicateError = false
                },
                label = { Text(text = stringResource(KMR.strings.series_name_label)) },
                isError = duplicateError,
                supportingText = if (duplicateError) {
                    { Text(text = stringResource(KMR.strings.series_name_duplicate)) }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
        confirmButton = {
            TextButton(
                enabled = newName.isNotBlank() && !isSaving,
                onClick = {
                    val trimmed = newName.trim()
                    if (trimmed.isEmpty()) return@TextButton
                    if (trimmed == currentName) {
                        onDismissRequest()
                        return@TextButton
                    }
                    isSaving = true
                    scope.launch {
                        when (onRename(trimmed)) {
                            SeriesGroupRepository.RenameResult.Success -> onDismissRequest()
                            SeriesGroupRepository.RenameResult.DuplicateName -> duplicateError = true
                            SeriesGroupRepository.RenameResult.BlankName -> Unit
                            SeriesGroupRepository.RenameResult.NotFound -> onDismissRequest()
                        }
                        isSaving = false
                    }
                },
            ) {
                Text(text = stringResource(MR.strings.action_ok))
            }
        },
    )
}

@Composable
fun SeriesCoverDialog(
    folder: LibraryDisplayEntry.SeriesFolder,
    onDismissRequest: () -> Unit,
    onPickFromGallery: () -> Unit,
    onEnterUrl: () -> Unit,
    onSelectMemberCover: (mangaId: Long) -> Unit,
    onResetToCollage: () -> Unit,
) {
    val censorEnabled = LocalCensorEnabled.current
    val selectedMemberId = (folder.coverChoice as? SeriesFolderPolicy.CoverChoice.MemberManga)?.mangaId
    val isCustomUrl = folder.coverChoice is SeriesFolderPolicy.CoverChoice.CustomUrl
    val isCollage = folder.coverChoice is SeriesFolderPolicy.CoverChoice.Collage

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(KMR.strings.series_cover_choose)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall)) {
                SeriesDialogActionRow(
                    icon = Icons.Outlined.PhotoLibrary,
                    label = stringResource(KMR.strings.series_cover_from_gallery),
                    onClick = {
                        onDismissRequest()
                        onPickFromGallery()
                    },
                )
                SeriesDialogActionRow(
                    icon = Icons.Outlined.Link,
                    label = stringResource(KMR.strings.series_cover_from_url),
                    tint = if (isCustomUrl) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    onClick = {
                        onDismissRequest()
                        onEnterUrl()
                    },
                )
                SeriesDialogActionRow(
                    icon = Icons.Outlined.GridView,
                    label = stringResource(KMR.strings.series_cover_auto_collage),
                    tint = if (isCollage) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    onClick = {
                        onDismissRequest()
                        onResetToCollage()
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = MaterialTheme.padding.extraSmall))
                Text(
                    text = stringResource(KMR.strings.series_cover_from_member),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = MaterialTheme.padding.extraSmall),
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                ) {
                    items(
                        items = folder.members,
                        key = { it.id },
                    ) { item ->
                        val manga = item.libraryManga.manga
                        val shouldCensor = censorEnabled && manga.isLewd()
                        val displayTitle = if (shouldCensor) {
                            stringResource(KMR.strings.censored_title)
                        } else {
                            manga.title
                        }
                        val isPicked = selectedMemberId == manga.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onDismissRequest()
                                    onSelectMemberCover(manga.id)
                                }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MangaCover.Book(
                                data = MangaCoverModel(
                                    mangaId = manga.id,
                                    sourceId = manga.source,
                                    isMangaFavorite = manga.favorite,
                                    ogUrl = manga.thumbnailUrl,
                                    lastModified = manga.coverLastModified,
                                ),
                                modifier = Modifier
                                    .width(36.dp)
                                    .then(if (shouldCensor) Modifier.blur(12.dp) else Modifier),
                            )
                            Spacer(modifier = Modifier.width(MaterialTheme.padding.small))
                            Text(
                                text = displayTitle,
                                modifier = Modifier
                                    .weight(1f)
                                    .then(if (shouldCensor) Modifier.blur(4.dp) else Modifier),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (isPicked) {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
    )
}

@Composable
fun SeriesCoverUrlDialog(
    initialUrl: String?,
    onDismissRequest: () -> Unit,
    onConfirm: (url: String) -> Boolean,
) {
    var coverUrl by remember(initialUrl) { mutableStateOf(initialUrl.orEmpty()) }
    var invalidUrlError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(KMR.strings.series_cover_from_url)) },
        text = {
            OutlinedTextField(
                value = coverUrl,
                onValueChange = {
                    coverUrl = it
                    invalidUrlError = false
                },
                label = { Text(text = stringResource(KMR.strings.series_cover_from_url)) },
                placeholder = { Text(text = stringResource(KMR.strings.series_cover_url_hint)) },
                trailingIcon = if (coverUrl.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = {
                                coverUrl = ""
                                invalidUrlError = false
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Clear,
                                contentDescription = stringResource(MR.strings.action_reset),
                            )
                        }
                    }
                } else {
                    null
                },
                isError = invalidUrlError,
                supportingText = if (invalidUrlError) {
                    { Text(text = stringResource(KMR.strings.series_cover_url_invalid)) }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
        confirmButton = {
            TextButton(
                enabled = coverUrl.isNotBlank(),
                onClick = {
                    if (onConfirm(coverUrl)) {
                        onDismissRequest()
                    } else {
                        invalidUrlError = true
                    }
                },
            ) {
                Text(text = stringResource(MR.strings.action_ok))
            }
        },
    )
}

@Composable
fun ReorderSeriesDialog(
    folder: LibraryDisplayEntry.SeriesFolder,
    onDismissRequest: () -> Unit,
    onConfirm: (orderedMangaIds: List<Long>) -> Unit,
) {
    val censorEnabled = LocalCensorEnabled.current
    val orderedMembers = remember(folder.seriesId, folder.members) {
        folder.members.toMutableStateList()
    }
    val listState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        val moved = orderedMembers.removeAt(from.index)
        orderedMembers.add(to.index, moved)
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(KMR.strings.action_reorder_series)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(
                    text = stringResource(KMR.strings.series_reorder_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp),
                ) {
                    itemsIndexed(
                        items = orderedMembers,
                        key = { _, item -> item.id },
                    ) { index, item ->
                        val manga = item.libraryManga.manga
                        val shouldCensor = censorEnabled && manga.isLewd()
                        val displayTitle = if (shouldCensor) {
                            stringResource(KMR.strings.censored_title)
                        } else {
                            manga.title
                        }
                        ReorderableItem(reorderableState, key = item.id) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DragHandle,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .padding(end = MaterialTheme.padding.small)
                                        .draggableHandle(),
                                )
                                Text(
                                    text = "${index + 1}.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(24.dp),
                                )
                                MangaCover.Square(
                                    data = MangaCoverModel(
                                        mangaId = manga.id,
                                        sourceId = manga.source,
                                        isMangaFavorite = manga.favorite,
                                        ogUrl = manga.thumbnailUrl,
                                        lastModified = manga.coverLastModified,
                                    ),
                                    modifier = Modifier
                                        .size(36.dp)
                                        .then(if (shouldCensor) Modifier.blur(12.dp) else Modifier),
                                )
                                Spacer(modifier = Modifier.width(MaterialTheme.padding.small))
                                Text(
                                    text = displayTitle,
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(if (shouldCensor) Modifier.blur(4.dp) else Modifier),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismissRequest()
                    onConfirm(orderedMembers.map { it.id })
                },
            ) {
                Text(text = stringResource(MR.strings.action_ok))
            }
        },
    )
}

@Composable
fun AddTitlesToSeriesDialog(
    seriesName: String,
    allLibraryItems: List<LibraryItem>,
    currentMemberIds: Set<Long>,
    seriesNameByMangaId: Map<Long, String>,
    onDismissRequest: () -> Unit,
    onConfirm: (selectedMangaIds: List<Long>) -> Unit,
) {
    val censorEnabled = LocalCensorEnabled.current
    var query by remember { mutableStateOf("") }
    val checkedIds = remember(seriesName, currentMemberIds) {
        mutableStateListOf<Long>().apply { addAll(currentMemberIds) }
    }
    val checkedSet = checkedIds.toSet()

    val sortedAndFiltered = remember(allLibraryItems, query, currentMemberIds) {
        val needle = query.trim().lowercase()
        allLibraryItems
            .asSequence()
            .filter { needle.isEmpty() || it.libraryManga.manga.title.lowercase().contains(needle) }
            .sortedWith(
                compareByDescending<LibraryItem> { it.id in currentMemberIds }
                    .thenBy { it.libraryManga.manga.title.lowercase() },
            )
            .toList()
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(KMR.strings.action_add_titles_to_series)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(
                    text = stringResource(KMR.strings.series_add_titles_hint, seriesName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(text = stringResource(MR.strings.action_search)) },
                    leadingIcon = {
                        Icon(imageVector = Icons.Outlined.Search, contentDescription = null)
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(imageVector = Icons.Outlined.Clear, contentDescription = null)
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                ) {
                    items(
                        items = sortedAndFiltered,
                        key = { it.id },
                    ) { item ->
                        val manga = item.libraryManga.manga
                        val isChecked = manga.id in checkedSet
                        val shouldCensor = censorEnabled && manga.isLewd()
                        val displayTitle = if (shouldCensor) {
                            stringResource(KMR.strings.censored_title)
                        } else {
                            manga.title
                        }
                        val existingSeriesName = seriesNameByMangaId[manga.id]
                            ?.takeUnless { it == seriesName }
                        val toggle: () -> Unit = {
                            if (isChecked) {
                                checkedIds.remove(manga.id)
                            } else {
                                checkedIds.add(manga.id)
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = toggle)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { toggle() },
                            )
                            MangaCover.Square(
                                data = MangaCoverModel(
                                    mangaId = manga.id,
                                    sourceId = manga.source,
                                    isMangaFavorite = manga.favorite,
                                    ogUrl = manga.thumbnailUrl,
                                    lastModified = manga.coverLastModified,
                                ),
                                modifier = Modifier
                                    .size(36.dp)
                                    .then(if (shouldCensor) Modifier.blur(12.dp) else Modifier),
                            )
                            Spacer(modifier = Modifier.width(MaterialTheme.padding.small))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = displayTitle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = if (shouldCensor) Modifier.blur(4.dp) else Modifier,
                                )
                                if (existingSeriesName != null) {
                                    Text(
                                        text = stringResource(KMR.strings.series_moved_from_other, existingSeriesName),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismissRequest()
                    onConfirm(checkedIds.toList())
                },
            ) {
                Text(text = stringResource(MR.strings.action_ok))
            }
        },
    )
}

@Composable
fun DisbandSeriesConfirmDialog(
    seriesName: String,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(KMR.strings.series_disband_confirm_title, seriesName)) },
        text = { Text(text = stringResource(KMR.strings.series_disband_confirm_body)) },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismissRequest()
                    onConfirm()
                },
            ) {
                Text(
                    text = stringResource(KMR.strings.action_disband_series),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
    )
}
