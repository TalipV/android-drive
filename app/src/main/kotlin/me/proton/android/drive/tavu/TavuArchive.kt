package me.proton.android.drive.tavu

import me.proton.core.drive.drivelink.domain.entity.DriveLink
import me.proton.core.drive.drivelink.domain.extension.isNameEncrypted
import me.proton.core.drive.files.preview.tavu.isTavuArchive

/** TAVU: whether the preview opens this file as an archive. */
internal val DriveLink.File.isTavuArchive: Boolean
    get() = isTavuArchive(mimeType = mimeType, name = name.takeUnless { isNameEncrypted })
