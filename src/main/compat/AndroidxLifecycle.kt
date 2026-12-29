@file:Suppress("PackageDirectoryMismatch")

package androidx.lifecycle

import android.app.Application

open class AndroidViewModel(@Suppress("unused") private val application: Application) : ViewModel()
