@file:Suppress("PackageDirectoryMismatch")

package android.app

import android.content.Context
import app.pixie.pc.PcPaths

open class Application : Context(PcPaths.files, PcPaths.cache) {
    open fun onCreate() {}
}
