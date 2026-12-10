package com.edde746.plezy

import android.service.dreams.DreamService
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.edde746.plezy.ui.app.AmbientDreamContent

/** Fork: expose the ambient renderer to Android TV's system Screen saver picker, using the process's shared session. */
class AmbientDreamService : DreamService(), LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry get() = savedState.savedStateRegistry
    override val viewModelStore = ViewModelStore()
    private var compose: ComposeView? = null

    override fun onCreate() {
        super.onCreate()
        savedState.performAttach()
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false // Android consumes the waking key and finishes the dream.
        isFullscreen = true
        isScreenBright = false
        compose = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@AmbientDreamService)
            setViewTreeSavedStateRegistryOwner(this@AmbientDreamService)
            setViewTreeViewModelStoreOwner(this@AmbientDreamService)
        }
        setContentView(compose!!)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        registry.currentState = Lifecycle.State.RESUMED
        val process = application as PlezyApplication
        // Recreate after a stopped dream too: no composition or image request runs while it is stopped.
        compose?.setContent { AmbientDreamContent(process.product.root, process.platform) }
    }

    override fun onDreamingStopped() {
        // Dispose immediately: stop animations, cancel Coil's request and release its one bitmap.
        compose?.disposeComposition()
        registry.currentState = Lifecycle.State.CREATED
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        compose?.disposeComposition()
        compose = null
        super.onDetachedFromWindow()
    }

    override fun onDestroy() {
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
        super.onDestroy()
    }
}
