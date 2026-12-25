package app.tappir

import android.app.Application
import android.content.Context
import app.tappir.shell.Shell

class TappirApp : Application() {
    lateinit var shell: Shell
        private set

    override fun onCreate() {
        super.onCreate()
        shell = Shell(this)
        shell.start()
    }
}

val Context.shell: Shell get() = (applicationContext as TappirApp).shell
