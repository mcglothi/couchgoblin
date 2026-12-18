package com.edde746.plezy.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.edde746.plezy.data.settings.HomeDesign
import com.edde746.plezy.data.settings.HomeLayout
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.ButtonStyle
import com.edde746.plezy.ui.components.ConfirmDialog
import com.edde746.plezy.ui.components.ModalOverlay
import com.edde746.plezy.ui.components.OverlayActions
import com.edde746.plezy.ui.components.PlezyButton
import com.edde746.plezy.ui.components.TextFieldDialog
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.PlezyColors

private const val MAX_DESIGNS = 12
private const val MAX_NAME_LENGTH = 32

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeDesignsEditor(
    designs: List<HomeDesign>,
    draft: HomeLayout,
    onChange: (List<HomeDesign>) -> Unit,
    onLoad: (HomeDesign) -> Unit,
    close: () -> Unit,
) {
    val labels = T.homeEditor
    val atLimit = designs.size >= MAX_DESIGNS
    var selectedName by remember { mutableStateOf(designs.firstOrNull()?.name) }
    val selected = designs.firstOrNull { it.name.equals(selectedName, ignoreCase = true) } ?: designs.firstOrNull()

    var naming by remember { mutableStateOf(false) }
    val nameState = remember { TextFieldState() }
    var nameError by remember { mutableStateOf<String?>(null) }
    var confirmReplace by remember { mutableStateOf<HomeDesign?>(null) }
    var confirmDelete by remember { mutableStateOf<HomeDesign?>(null) }

    val loadFocus = remember { FocusRequester() }
    val firstFocus = remember { FocusRequester() }
    val saveAsFocus = remember { FocusRequester() }
    val doneFocus = remember { FocusRequester() }

    LaunchedEffect(nameState.text) {
        if (nameError != null) nameError = null
    }

    fun openSaveAs() {
        if (atLimit) return
        nameState.setTextAndPlaceCursorAtEnd("")
        nameError = null
        naming = true
    }

    ModalOverlay(
        title = labels.designs,
        onDismiss = close,
        initialFocus = if (designs.isNotEmpty()) firstFocus else saveAsFocus,
        maxWidth = 620.dp,
    ) {
        Text(
            text = labels.staged,
            style = MaterialTheme.typography.bodyMedium,
            color = PlezyColors.TextMuted,
        )

        if (atLimit) {
            Text(
                text = labels.limit,
                style = MaterialTheme.typography.bodySmall,
                color = PlezyColors.Primary,
                modifier = Modifier.layoutProbe("home.designs.limit", reportsFocus = false),
            )
        }

        if (designs.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                designs.forEachIndexed { index, design ->
                    val isSelected = selected?.name == design.name
                    DesignRow(
                        design = design,
                        selected = isSelected,
                        onSelect = { selectedName = design.name },
                        activate = { selectedName = design.name; loadFocus.requestFocus() },
                        modifier = Modifier
                            .then(if (index == 0) Modifier.focusRequester(firstFocus) else Modifier)
                            .focusProperties { right = loadFocus }.layoutProbe("home.designs.item.$index"),
                    )
                }
            }

            if (selected != null) {
                DesignSummary(selected)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlezyButton(
                        text = labels.load,
                        onClick = { onLoad(selected) },
                        modifier = Modifier.focusRequester(loadFocus).layoutProbe("home.designs.load"),
                        style = ButtonStyle.PRIMARY,
                        grows = false,
                    )
                    PlezyButton(
                        text = labels.replace,
                        onClick = { confirmReplace = selected },
                        modifier = Modifier.layoutProbe("home.designs.replace"),
                        style = ButtonStyle.SECONDARY,
                        grows = false,
                    )
                    PlezyButton(
                        text = labels.delete,
                        onClick = { confirmDelete = selected },
                        modifier = Modifier.layoutProbe("home.designs.delete"),
                        style = ButtonStyle.DESTRUCTIVE,
                        grows = false,
                    )
                }
            }
        }

        OverlayActions(primary = if (atLimit) doneFocus else saveAsFocus) {
            PlezyButton(
                text = labels.saveAs,
                onClick = ::openSaveAs,
                modifier = Modifier
                    .focusRequester(saveAsFocus)
                    .layoutProbe("home.designs.saveAs"),
                style = if (designs.isEmpty()) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                enabled = !atLimit,
                grows = false,
            )
            PlezyButton(
                text = labels.done,
                onClick = close,
                modifier = Modifier
                    .focusRequester(doneFocus)
                    .layoutProbe("home.designs.done"),
                style = ButtonStyle.TEXT,
                grows = false,
            )
        }
    }

    if (naming) {
        TextFieldDialog(
            title = labels.saveAs,
            state = nameState,
            onSubmit = { raw ->
                val trimmed = raw.trim()
                when {
                    designs.size >= MAX_DESIGNS -> nameError = labels.limit
                    trimmed.isEmpty() || trimmed.length > MAX_NAME_LENGTH -> nameError = labels.nameHint
                    designs.any { it.name.equals(trimmed, ignoreCase = true) } -> nameError = labels.nameHint
                    else -> {
                        val created = HomeDesign(trimmed, draft)
                        onChange(designs + created)
                        selectedName = created.name
                        naming = false
                    }
                }
            },
            onCancel = { naming = false },
            probe = "home.designs.name",
            label = labels.name,
            error = nameError,
            message = labels.nameHint,
        )
    }

    confirmReplace?.let { target ->
        ConfirmDialog(
            title = labels.replace,
            message = target.name,
            confirmLabel = labels.replace,
            onConfirm = {
                onChange(designs.map { if (it.name == target.name) it.copy(layout = draft) else it })
                selectedName = target.name
                confirmReplace = null
            },
            onCancel = { confirmReplace = null },
            probe = "home.designs.replace.dialog",
            destructive = false,
        )
    }

    confirmDelete?.let { target ->
        ConfirmDialog(
            title = labels.delete,
            message = target.name,
            confirmLabel = labels.delete,
            onConfirm = {
                val updated = designs.filterNot { it.name == target.name }
                onChange(updated)
                if (selectedName.equals(target.name, ignoreCase = true)) {
                    selectedName = updated.firstOrNull()?.name
                }
                confirmDelete = null
            },
            onCancel = { confirmDelete = null },
            probe = "home.designs.delete.dialog",
            destructive = true,
        )
    }
}

@Composable
private fun DesignRow(
    design: HomeDesign,
    selected: Boolean,
    onSelect: () -> Unit,
    activate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = MaterialTheme.shapes.medium
    val container = when {
        focused -> PlezyColors.Primary
        else -> PlezyColors.SurfaceHigh
    }
    val ink = if (focused) PlezyColors.OnPrimary else PlezyColors.Text
    val border = if (selected && !focused) BorderStroke(1.5.dp, PlezyColors.Primary) else null

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics { this.selected = selected }
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onSelect()
            }
            .clip(shape)
            .background(container)
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
            .clickable(onClick = activate)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (selected) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (focused) PlezyColors.OnPrimary else PlezyColors.Primary),
            )
        }
        Text(
            text = design.name,
            modifier = Modifier.weight(1f),
            color = ink,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DesignSummary(design: HomeDesign) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(PlezyColors.SurfaceHigh)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = design.name,
            style = MaterialTheme.typography.titleSmall,
            color = PlezyColors.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = formatDesignSummary(design.layout),
            style = MaterialTheme.typography.bodySmall,
            color = PlezyColors.TextMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatDesignSummary(layout: HomeLayout): String {
    val labels = T.homeEditor
    val detailsValue = if (layout.details) "${layout.height}%" else labels.hidden
    val shortcutsValue = if (layout.shortcuts) labels.visible else labels.hidden
    return listOf(
        "${T.sizes.posters} ${layout.posters}%",
        "${T.sizes.landscape} ${layout.landscape}%",
        "${labels.details} $detailsValue",
        "${labels.shortcuts} $shortcutsValue",
    ).joinToString(" · ")
}
