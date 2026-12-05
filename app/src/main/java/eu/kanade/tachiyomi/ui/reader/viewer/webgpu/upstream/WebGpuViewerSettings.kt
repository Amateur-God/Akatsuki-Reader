// KMK --> Preserve reviewed hook islands around imports; keep their contents manually sorted.
@file:Suppress("ktlint:standard:import-ordering")
// KMK <--

package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

// KMK --> Imports for the narrowed v60 panel and its upstream shader editors.
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import ca.mpreg.webgpuviewer.renderer.ImageFilterWgsl
import ca.mpreg.webgpuviewer.renderer.Sampler
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsViewModel
import eu.kanade.tachiyomi.util.system.launchOrToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import logcat.LogPriority
import sh.calvin.reorderable.ReorderableColumn
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.BaseSliderItem
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import java.text.NumberFormat
import kotlin.math.roundToInt
// KMK <--

// KMK --> Shared reader controls stay in ReadingModePage; only v60-specific controls live here.
/**
 * Adds the controls that have no Hyoukan equivalent. [showCropInsteadOfZoom] is resolved from the
 * existing reading-mode, page-layout, and dual-page preferences, not a second dual-page setting.
 */
@Composable
internal fun WebGpuViewerSettings(
    viewModel: ReaderSettingsViewModel,
    showCropInsteadOfZoom: Boolean,
) {
    if (showCropInsteadOfZoom) {
        val cropBorders by viewModel.preferences.cropBorders().collectAsState()
        if (cropBorders) {
            CheckboxItem(
                label = stringResource(MR.strings.pref_crop_instead_of_zoom),
                pref = viewModel.preferences.cropInsteadOfZoom,
            )
        }
    }

    CheckboxItem(
        label = stringResource(MR.strings.pref_disable_double_tap_gestures),
        pref = viewModel.preferences.disableDoubleTapGestures,
    )

    val context = LocalContext.current
    LaunchedEffect(Unit) {
        WebGpuShaders.prune(
            context,
            listOf(
                viewModel.preferences.imageFilters,
                viewModel.preferences.tileFilters,
                viewModel.preferences.upscaler,
                viewModel.preferences.downscaler,
            ),
        )
    }

    CheckboxItem(
        label = stringResource(MR.strings.pref_fast_rendering_only),
        pref = viewModel.preferences.fastRenderingOnly,
    )
    val fastRenderingOnly by viewModel.preferences.fastRenderingOnly.collectAsState()
    if (!fastRenderingOnly) {
        ShaderList(MR.strings.pref_image_filters, viewModel.preferences.imageFilters)
        ShaderList(MR.strings.pref_tile_filters, viewModel.preferences.tileFilters)
        SamplerItem(MR.strings.pref_upscaler, Sampler.CATMULL_ROM_FILE, viewModel.preferences.upscaler)
        SamplerItem(MR.strings.pref_downscaler, Sampler.BOX_FILE, viewModel.preferences.downscaler)

        CheckboxItem(
            label = stringResource(MR.strings.pref_hold_until_final),
            pref = viewModel.preferences.holdUntilFinal,
        )
    }
}
// KMK <--

/** Imports into [pref] - see [WebGpuShaders.import]. Shows its own errors. */
@Composable
private fun rememberShaderPicker(pref: Preference<List<WebGpuShader>>, sampler: Boolean): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }

    val pickShader = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                WebGpuShaders.import(context, uri, pref, sampler)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e)
                error = e.message ?: e.toString()
            }
        }
    }

    error?.let { message ->
        AlertDialog(
            onDismissRequest = { error = null },
            confirmButton = {
                TextButton(onClick = { error = null }) {
                    Text(stringResource(MR.strings.action_ok))
                }
            },
            title = { Text(stringResource(MR.strings.image_filter_invalid)) },
            text = {
                SelectionContainer(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = message,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
        )
    }

    return { pickShader.launchOrToast(context, arrayOf("*/*")) }
}

@Composable
private fun SamplerItem(labelRes: StringResource, defaultName: String, pref: Preference<List<WebGpuShader>>) {
    val context = LocalContext.current
    val shader = pref.collectAsState().value.firstOrNull()
    val pick = rememberShaderPicker(pref, sampler = true)
    val params by produceState(emptyList<ImageFilterWgsl.Param>(), shader?.file) {
        value = shader?.let { WebGpuShaders.params(context, it, sampler = true) }.orEmpty()
    }
    var expanded by rememberSaveable(shader?.file) { mutableStateOf(false) }

    HeadingItem(labelRes)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = SettingsItemsPaddings.Horizontal, end = MaterialTheme.padding.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = shader?.name ?: defaultName,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        TextButton(onClick = pick) {
            Text(stringResource(MR.strings.action_choose_shader))
        }
        if (params.isNotEmpty()) {
            IconButton(onClick = { expanded = !expanded }) {
                Icon(
                    imageVector = if (expanded) {
                        // KMK --> Existing app Material icon set; Mihon's icons module is absent.
                        Icons.Rounded.KeyboardArrowUp
                        // KMK <--
                    } else {
                        // KMK --> Existing app Material icon set; Mihon's icons module is absent.
                        Icons.Rounded.KeyboardArrowDown
                        // KMK <--
                    },
                    contentDescription = stringResource(MR.strings.shader_parameters),
                )
            }
        }
        shader?.let {
            IconButton(onClick = { WebGpuShaders.remove(context, pref, it) }) {
                Icon(
                    // KMK --> Existing app Material icon set; Mihon's icons module is absent.
                    imageVector = Icons.Rounded.Delete,
                    // KMK <--
                    contentDescription = stringResource(MR.strings.action_remove),
                )
            }
        }
    }
    if (shader != null && expanded) ShaderParams(pref, shader, params)
}

@Composable
private fun ShaderList(labelRes: StringResource, pref: Preference<List<WebGpuShader>>) {
    val context = LocalContext.current
    val filters by pref.collectAsState()
    val pick = rememberShaderPicker(pref, sampler = false)

    HeadingItem(labelRes)
    ReorderableColumn(
        list = filters,
        onSettle = { from, to ->
            // The indices are into the list as drawn, which the preference may have moved past.
            val moved = filters.toMutableList().apply { add(to, removeAt(from)) }
            val current = pref.get()
            val files = current.mapTo(HashSet()) { it.file }
            val kept = moved.filter { it.file in files }
            val keptFiles = kept.mapTo(HashSet()) { it.file }
            pref.set(kept + current.filter { it.file !in keptFiles })
        },
    ) { _, shader, _ ->
        key(shader.file) {
            val params by produceState(emptyList<ImageFilterWgsl.Param>(), shader.file) {
                value = WebGpuShaders.params(context, shader)
            }
            var expanded by rememberSaveable { mutableStateOf(false) }
            ReorderableItem {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = SettingsItemsPaddings.Horizontal, end = MaterialTheme.padding.small),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            // KMK --> Existing app Material icon set; Mihon's icons module is absent.
                            imageVector = Icons.Rounded.DragHandle,
                            // KMK <--
                            contentDescription = null,
                            modifier = Modifier.draggableHandle(),
                        )
                        Text(
                            text = shader.name,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = MaterialTheme.padding.medium),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (params.isNotEmpty()) {
                            IconButton(onClick = { expanded = !expanded }) {
                                Icon(
                                    imageVector = if (expanded) {
                                        // KMK --> Existing app Material icon set; Mihon's icons module is absent.
                                        Icons.Rounded.KeyboardArrowUp
                                        // KMK <--
                                    } else {
                                        // KMK --> Existing app Material icon set; Mihon's icons module is absent.
                                        Icons.Rounded.KeyboardArrowDown
                                        // KMK <--
                                    },
                                    contentDescription = stringResource(MR.strings.shader_parameters),
                                )
                            }
                        }
                        IconButton(
                            onClick = { WebGpuShaders.remove(context, pref, shader) },
                        ) {
                            Icon(
                                // KMK --> Existing app Material icon set; Mihon's icons module is absent.
                                imageVector = Icons.Rounded.Delete,
                                // KMK <--
                                contentDescription = stringResource(MR.strings.action_delete),
                            )
                        }
                    }
                    if (expanded) ShaderParams(pref, shader, params)
                }
            }
        }
    }
    TextButton(
        onClick = pick,
        modifier = Modifier.padding(horizontal = SettingsItemsPaddings.Horizontal - MaterialTheme.padding.small),
    ) {
        // KMK --> Existing app Material icon set; Mihon's icons module is absent.
        Icon(imageVector = Icons.Rounded.Add, contentDescription = null)
        // KMK <--
        Text(
            text = stringResource(MR.strings.action_add_shader),
            modifier = Modifier.padding(start = MaterialTheme.padding.small),
        )
    }
}

private const val SLIDER_POSITIONS = 100

@Composable
private fun ShaderParams(
    pref: Preference<List<WebGpuShader>>,
    shader: WebGpuShader,
    params: List<ImageFilterWgsl.Param>,
) {
    val format = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 3 } }
    params.forEach { param ->
        key(param.name) {
            val value = shader.values[param.name] ?: param.default
            val integer = param.type != ImageFilterWgsl.ParamType.Float

            // The default is stored as no value, so a later default in the file takes over.
            fun set(new: Float?) = WebGpuShaders.setValue(pref, shader, param.name, new?.takeIf { it != param.default })

            val min = param.minimum
            val max = param.maximum
            val title = param.name
            val meta = if (min != null && max != null) {
                stringResource(
                    MR.strings.shader_param_range,
                    format.format(min),
                    format.format(max),
                    format.format(param.default),
                )
            } else {
                stringResource(MR.strings.shader_param_default, format.format(param.default))
            }
            val subtitle = listOf(param.description, meta).filter { it.isNotEmpty() }.joinToString("\n")

            Row(verticalAlignment = Alignment.CenterVertically) {
                val itemModifier = Modifier
                    .weight(1f)
                    .padding(start = SettingsItemsPaddings.Horizontal, top = SettingsItemsPaddings.Vertical)
                if (param.type == ImageFilterWgsl.ParamType.Bool) {
                    val checked = value != 0f
                    Row(
                        modifier = itemModifier.toggleable(
                            value = checked,
                            role = Role.Checkbox,
                            onValueChange = { set(if (it) 1f else 0f) },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(text = title, style = MaterialTheme.typography.bodyMedium)
                            if (param.description.isNotEmpty()) {
                                Text(text = param.description, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Checkbox(checked = checked, onCheckedChange = null)
                    }
                } else if (param.type == ImageFilterWgsl.ParamType.Enum) {
                    Column(itemModifier) {
                        Text(text = title, style = MaterialTheme.typography.bodyMedium)
                        if (param.description.isNotEmpty()) {
                            Text(text = param.description, style = MaterialTheme.typography.bodySmall)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                            param.options.forEachIndexed { i, option ->
                                FilterChip(
                                    selected = value.roundToInt() == i,
                                    onClick = { set(i.toFloat()) },
                                    label = { Text(option) },
                                )
                            }
                        }
                    }
                } else if (min != null && max != null && max > min) {
                    val span = max - min
                    val positions = if (integer && span <= SLIDER_POSITIONS) span.toInt() else SLIDER_POSITIONS
                    val position = ((value - min) / span * positions).roundToInt().coerceIn(0, positions)
                    BaseSliderItem(
                        value = position,
                        valueRange = 0..positions,
                        title = title,
                        subtitle = subtitle,
                        valueString = format.format(value),
                        onChange = {
                            val new = min + span * it / positions
                            set(if (integer) new.roundToInt().toFloat() else new)
                        },
                        titleStyle = MaterialTheme.typography.bodyMedium,
                        pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = itemModifier,
                    )
                } else {
                    var text by remember(value) { mutableStateOf(format.format(value)) }
                    OutlinedTextField(
                        value = text,
                        onValueChange = { new ->
                            text = new
                            val parsed = runCatching { format.parse(new)?.toFloat() }.getOrNull()
                            if (parsed != null && parsed.isFinite()) {
                                set(if (integer) parsed.roundToInt().toFloat() else parsed)
                            }
                        },
                        label = { Text(title) },
                        supportingText = { Text(subtitle) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = itemModifier,
                    )
                }
                IconButton(
                    onClick = { set(null) },
                    enabled = param.name in shader.values,
                    modifier = Modifier.padding(end = MaterialTheme.padding.small),
                ) {
                    Icon(
                        // KMK --> Existing app Material icon set; Mihon's icons module is absent.
                        imageVector = Icons.Rounded.Refresh,
                        // KMK <--
                        contentDescription = stringResource(MR.strings.action_reset),
                    )
                }
            }
        }
    }
}
