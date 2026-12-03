/*
 * Copyright (c) 2023 Proton AG.
 * This file is part of Proton Drive.
 *
 * Proton Drive is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Proton Drive is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Proton Drive.  If not, see <https://www.gnu.org/licenses/>.
 */

package me.proton.android.drive.usecase

import timber.log.Timber
import javax.inject.Inject

/**
 * TAVU: upstream's release version of this class is missing in the public repository (its
 * `.gitignore` excludes the folder), so release builds do not compile. The app calls it only in
 * debug and alpha builds, so this version never writes a log file.
 */
class GetFileLoggerTree @Inject constructor() {
    operator fun invoke(): Result<Timber.Tree> =
        Result.failure(UnsupportedOperationException("No file logging in release builds"))
}
