package dev.phoneagent.app

import android.app.Application
import android.content.Context
import dev.phoneagent.app.shell.Shell

class PhoneAgentApp : Application() {
    lateinit var shell: Shell
        private set

    override fun onCreate() {
        super.onCreate()
        shell = Shell(this)
        shell.start()
    }
}

val Context.shell: Shell get() = (applicationContext as PhoneAgentApp).shell
