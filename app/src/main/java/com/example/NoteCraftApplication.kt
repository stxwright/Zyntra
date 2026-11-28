package com.example

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.example.core.audio.AudioEngineController
import com.example.core.automation.AutomationRuntime
import com.example.core.common.SettingsRepository
import com.example.core.database.NoteCraftDatabase
import com.example.core.midi.MidiHardwareManager
import com.example.core.project.ProjectRepository

class NoteCraftApplication : Application() {
    val database by lazy { NoteCraftDatabase.getInstance(this) }
    val projectRepository by lazy { ProjectRepository(this, database) }
    val settingsRepository by lazy { SettingsRepository(this) }
    val audioController by lazy { AudioEngineController(this) }
    val midiManager by lazy { MidiHardwareManager(this) }

    /**
     * In-process semantic automation host. The debug-only ContentProvider and instrumentation
     * tests use this same object; release builds do not expose an external RPC surface.
     */
    val automation by lazy { AutomationRuntime(this) }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) {
                automation.onActivityResumed(activity)
            }
            override fun onActivityPaused(activity: Activity) {
                automation.onActivityPaused(activity)
            }
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
