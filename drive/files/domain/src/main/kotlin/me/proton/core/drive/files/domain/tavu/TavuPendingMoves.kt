package me.proton.core.drive.files.domain.tavu

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import me.proton.core.drive.link.domain.entity.LinkId

/**
 * TAVU: files and folders that are being moved. The folder list hides them at once, so a move shows
 * right away instead of after the server answered (which can take half a minute); the move worker
 * removes them again when it is done (on failure they reappear and a dialog says so).
 */
object TavuPendingMoves {

    private val pending = MutableStateFlow<Set<LinkId>>(emptySet())

    val ids: StateFlow<Set<LinkId>> = pending

    fun add(linkIds: Collection<LinkId>) = pending.update { it + linkIds }

    fun remove(linkIds: Collection<LinkId>) = pending.update { it - linkIds.toSet() }

    /**
     * Shows a dialog over the app that must be confirmed (the app's `TavuErrorDialogActivity`; by name,
     * as this module does not know the app).
     */
    fun showError(context: Context, message: String) {
        runCatching {
            context.startActivity(
                Intent()
                    .setClassName(context.packageName, ERROR_ACTIVITY)
                    .putExtra(EXTRA_MESSAGE, message)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    const val EXTRA_MESSAGE = "tavu_message"
    private const val ERROR_ACTIVITY = "me.proton.android.drive.tavu.TavuErrorDialogActivity"
}
