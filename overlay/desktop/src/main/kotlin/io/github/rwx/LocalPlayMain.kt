package io.github.rwx

import com.corrodinggames.rts.gameFramework.ReplayEngine

/** Arms native recording before launching the normal local desktop lobby. */
object LocalPlayMain {
    @JvmStatic
    fun main(args: Array<String>) {
        ReplayEngine.requestLocalRecording()
        DesktopMain.main(args)
    }
}
