package pe.boniface.lipi.app

import android.app.Application

class LipiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The :engine process only hosts EngineService.
        if (isMainProcess(Application.getProcessName(), packageName)) {
            CrashGuard.install(filesDir) // the bubble's service lives here: a bug must not end it
            AppGraph.init(this)
        }
    }

    companion object {
        fun isMainProcess(processName: String, packageName: String): Boolean = processName == packageName
    }
}
