package me.proton.android.drive.tavu

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import me.proton.android.drive.R
import me.proton.core.drive.files.domain.tavu.TavuPendingMoves

/**
 * TAVU: a dialog over the app that must be confirmed: an action that already looked done (e.g. a move)
 * failed in the background.
 */
class TavuErrorDialogActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AlertDialog.Builder(this)
            .setTitle(R.string.tavu_action_failed_title)
            .setMessage(intent.getStringExtra(TavuPendingMoves.EXTRA_MESSAGE).orEmpty())
            .setPositiveButton(android.R.string.ok, null)
            .setOnDismissListener { finish() }
            .show()
    }
}
