// TAVU: browses a password-protected 7z or ZIP archive inside the preview, see TAVU_CHANGES.md.
package me.proton.core.drive.files.preview.tavu

import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import me.proton.core.compose.theme.ProtonDimens
import me.proton.core.compose.theme.ProtonTheme
import me.proton.core.compose.theme.defaultNorm
import me.proton.core.compose.theme.defaultSmallWeak
import me.proton.core.drive.base.domain.entity.Bytes
import me.proton.core.drive.base.domain.entity.FileTypeCategory
import me.proton.core.drive.base.domain.entity.toFileTypeCategory
import me.proton.core.drive.base.presentation.component.ProtonSolidButton
import me.proton.core.drive.base.presentation.component.protonOutlineTextFieldColors
import me.proton.core.drive.base.presentation.extension.asHumanReadableString
import me.proton.core.drive.base.presentation.extension.iconResId
import me.proton.core.drive.files.preview.R
import me.proton.core.drive.files.preview.presentation.component.MediaPreview
import me.proton.core.drive.files.preview.presentation.component.PreviewComposable
import me.proton.core.drive.files.preview.presentation.component.PreviewContent
import me.proton.core.drive.files.preview.presentation.component.event.PreviewViewEvent
import me.proton.core.drive.files.preview.presentation.component.toComposable
import me.proton.core.drive.base.presentation.R as BasePresentation
import me.proton.core.drive.i18n.R as I18N
import me.proton.core.presentation.R as CorePresentation

/** Whether the preview opens this file as an archive; pass [name] only when it is decrypted. */
fun isTavuArchive(mimeType: String, name: String?): Boolean = when (mimeType.toFileTypeCategory()) {
    FileTypeCategory.Zip,
    FileTypeCategory.Unknown -> mimeType.lowercase() in archiveMimeTypes ||
        name?.substringAfterLast('.', "")?.lowercase() in setOf("7z", "zip")
    else -> false
}

private val archiveMimeTypes = setOf(
    "application/x-7z-compressed",
    "application/x-zip-compressed",
    "application/zip",
)

@Composable
@Suppress("LongParameterList")
fun TavuArchivePreview(
    uri: Uri,
    maxTextPreviewSize: Bytes,
    maxMarkdownPreviewSize: Bytes,
    isFullScreen: Boolean,
    isFocused: Boolean,
    topBarHeight: Dp,
    viewEvent: PreviewViewEvent,
    userScrollEnabled: MutableState<Boolean>,
    modifier: Modifier = Modifier,
) {
    val viewModel = hiltViewModel<TavuArchiveViewModel>(key = "tavu_archive_$uri")
    val state by viewModel.state.collectAsState()
    val isBrowsing = state.step == TavuArchiveStep.Browsing

    // Swiping to another file closes the archive.
    LaunchedEffect(isFocused, state.step) {
        if (!isFocused) {
            viewModel.close()
        } else if (state.step == TavuArchiveStep.Closed) {
            viewModel.open(uri)
        }
    }
    // Inside the archive a swipe must not leave it by accident.
    DisposableEffect(isFocused, isBrowsing) {
        if (isFocused) userScrollEnabled.value = !isBrowsing
        onDispose { if (isFocused) userScrollEnabled.value = true }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> viewModel.onStop()
                Lifecycle.Event.ON_START -> viewModel.onStart()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    BackHandler(
        enabled = isFocused && !isFullScreen &&
            (state.folder.isNotEmpty() || state.shown != null || state.unpacking != null),
    ) {
        viewModel.back()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = topBarHeight),
    ) {
        val shown = state.shown
        when {
            shown != null -> {
                if (!isFullScreen) BackRow(title = shown.entry.name, onBack = viewModel::back)
                ShownFile(
                    file = shown,
                    maxTextPreviewSize = maxTextPreviewSize,
                    maxMarkdownPreviewSize = maxMarkdownPreviewSize,
                    isFullScreen = isFullScreen,
                    viewEvent = viewEvent,
                    onFailed = viewModel::onRenderFailed,
                )
            }
            state.step == TavuArchiveStep.Password -> PasswordForm(
                messageResId = state.messageResId,
                onUnlock = viewModel::unlock,
            )
            state.step == TavuArchiveStep.Browsing -> FileList(
                state = state,
                onBack = viewModel::back,
                onNode = { node ->
                    val file = node.file
                    when {
                        file == null -> viewModel.openFolder(node.path)
                        file.name.previewComposable() == null ->
                            viewModel.showMessage(R.string.tavu_archive_no_preview)
                        file.name.previewComposable() == PreviewComposable.Text &&
                            file.size > maxTextPreviewSize.value ->
                            viewModel.showMessage(R.string.tavu_archive_text_too_large)
                        else -> viewModel.show(file)
                    }
                },
            )
            state.step == TavuArchiveStep.Failed -> CenteredBox {
                Message(state.messageResId ?: R.string.tavu_archive_damaged)
            }
            else -> CenteredBox { CircularProgressIndicator() }
        }
    }
}

@Composable
private fun PasswordForm(messageResId: Int?, onUnlock: (String) -> Unit) {
    // Not saveable on purpose: a saved state would put the password on disk.
    var password by remember { mutableStateOf("") }
    var isVisible by remember { mutableStateOf(false) }
    val unlock = { if (password.isNotEmpty()) onUnlock(password) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(ProtonDimens.DefaultSpacing),
        verticalArrangement = Arrangement.spacedBy(ProtonDimens.DefaultSpacing),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(FileTypeCategory.Zip.iconResId),
            contentDescription = null,
            modifier = Modifier.size(64.dp),
        )
        Text(
            text = stringResource(R.string.tavu_archive_password_hint),
            style = ProtonTheme.typography.defaultSmallWeak,
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(stringResource(R.string.tavu_archive_password)) },
            singleLine = true,
            isError = messageResId != null,
            supportingText = messageResId?.let { { Message(it) } },
            visualTransformation = if (isVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { unlock() }),
            trailingIcon = {
                IconButton(onClick = { isVisible = !isVisible }) {
                    Icon(
                        painter = painterResource(
                            if (isVisible) CorePresentation.drawable.ic_proton_eye_slash
                            else CorePresentation.drawable.ic_proton_eye
                        ),
                        contentDescription = stringResource(R.string.tavu_archive_show_password),
                        tint = ProtonTheme.colors.iconNorm,
                    )
                }
            },
            colors = TextFieldDefaults.protonOutlineTextFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )
        ProtonSolidButton(
            onClick = unlock,
            enabled = password.isNotEmpty(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = ProtonDimens.ListItemHeight),
        ) {
            Text(stringResource(R.string.tavu_archive_open))
        }
    }
}

@Composable
private fun FileList(
    state: TavuArchiveState,
    onBack: () -> Unit,
    onNode: (TavuArchiveNode) -> Unit,
) {
    val context = LocalContext.current
    val nodes = remember(state.files, state.folder) { state.files.childrenOf(state.folder) }
    if (state.folder.isNotEmpty()) BackRow(title = state.folder, onBack = onBack)
    if (state.isWeaklyEncrypted) Message(R.string.tavu_archive_weak, Modifier.padding(ProtonDimens.DefaultSpacing))
    state.messageResId?.let { Message(it, Modifier.padding(ProtonDimens.DefaultSpacing)) }
    if (nodes.isEmpty()) {
        CenteredBox {
            Text(stringResource(R.string.tavu_archive_empty), style = ProtonTheme.typography.defaultSmallWeak)
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding()) {
        items(nodes) { node ->
            val file = node.file
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNode(node) }
                    .heightIn(min = 64.dp)
                    .padding(horizontal = ProtonDimens.DefaultSpacing, vertical = ProtonDimens.SmallSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ProtonDimens.DefaultSpacing),
            ) {
                Image(
                    painter = painterResource(
                        if (file == null) BasePresentation.drawable.ic_folder_48 else node.name.category().iconResId
                    ),
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = node.name,
                        style = ProtonTheme.typography.defaultNorm,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (file != null && file.size >= 0) {
                        Text(
                            text = Bytes(file.size).asHumanReadableString(context),
                            style = ProtonTheme.typography.defaultSmallWeak,
                        )
                    }
                }
                if (file != null && state.unpacking == file) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}

@Composable
private fun ShownFile(
    file: TavuShownFile,
    maxTextPreviewSize: Bytes,
    maxMarkdownPreviewSize: Bytes,
    isFullScreen: Boolean,
    viewEvent: PreviewViewEvent,
    onFailed: (Throwable) -> Unit,
) {
    val composable = file.entry.name.previewComposable() ?: return
    if (composable == PreviewComposable.Video || composable == PreviewComposable.Sound) {
        // Own player instead of the preview's shared one: it must let go of the file when it closes.
        val context = LocalContext.current
        val player = remember(file.uri) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(file.uri))
                prepare()
            }
        }
        DisposableEffect(player) { onDispose { player.release() } }
        MediaPreview(
            player = player,
            isFullScreen = isFullScreen,
            mediaControllerVisibility = viewEvent.mediaControllerVisibility,
            onRenderSucceeded = {},
        )
        return
    }
    // Rendering and downloading here concern the unpacked file, not the archive of this page.
    val fileViewEvent = remember(viewEvent) {
        object : PreviewViewEvent by viewEvent {
            override val onRenderSucceeded: (Any) -> Unit = {}
            override val onRenderFailed: (Throwable, Any) -> Unit = { error, _ -> onFailed(error) }
            override val onDownload: () -> Unit = {}
            override val onTooLargeToPreview: (Any) -> Unit = {}
        }
    }
    PreviewContent(
        source = file.uri,
        thumbnailSource = null,
        title = file.entry.name,
        host = "",
        appVersionHeader = "",
        maxTextPreviewSize = maxTextPreviewSize,
        maxMarkdownPreviewSize = maxMarkdownPreviewSize,
        previewComposable = composable,
        isFullScreen = isFullScreen,
        viewEvent = fileViewEvent,
        topBarHeight = 0.dp,
        isFocused = false,
        userScrollEnabled = remember { mutableStateOf(false) },
    )
}

@Composable
private fun BackRow(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onBack)
            .heightIn(min = 48.dp)
            .padding(horizontal = ProtonDimens.DefaultSpacing),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ProtonDimens.DefaultSpacing),
    ) {
        Icon(
            painter = painterResource(CorePresentation.drawable.ic_arrow_back),
            contentDescription = stringResource(I18N.string.common_back_action),
            tint = ProtonTheme.colors.iconNorm,
        )
        Text(
            text = title,
            style = ProtonTheme.typography.defaultNorm,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Message(messageResId: Int, modifier: Modifier = Modifier) {
    Text(text = stringResource(messageResId), color = ProtonTheme.colors.notificationError, modifier = modifier)
}

@Composable
private fun CenteredBox(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(ProtonDimens.DefaultSpacing),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** What shows a file of this name, or null when the app has no preview for it. */
private fun String.previewComposable(): PreviewComposable? =
    if (extension() in textExtensions) {
        PreviewComposable.Text
    } else {
        category().toComposable().takeIf { it in supportedPreviews }
    }

private fun String.category(): FileTypeCategory = MimeTypeMap.getSingleton()
    .getMimeTypeFromExtension(extension())
    ?.toFileTypeCategory()
    ?: if (extension() in textExtensions) FileTypeCategory.Text else FileTypeCategory.Unknown

private fun String.extension() = substringAfterLast('.', "").lowercase()

private val supportedPreviews = setOf(
    PreviewComposable.Image,
    PreviewComposable.Sound,
    PreviewComposable.Video,
    PreviewComposable.Pdf,
    PreviewComposable.Text,
)

/** Plain text the system knows under another type or not at all, such as Proton's recovery file (asc). */
private val textExtensions = setOf(
    "txt", "md", "log", "asc", "csv", "json", "xml", "html", "yml", "yaml", "ini", "cfg", "conf", "pem", "key",
)
