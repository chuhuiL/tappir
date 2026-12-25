package dev.phoneagent.app.control

import android.graphics.Rect
import dev.phoneagent.core.contract.PhoneDriver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The way into this package for the rest of the app. */
object PhoneControl {
    private val on = MutableStateFlow(false)

    /**
     * The running service, null while the owner has it switched off. It is a [PhoneDriver] and also the context for
     * windows of the type TYPE_ACCESSIBILITY_OVERLAY. Don't keep it: after a restart there is a new one.
     */
    @Volatile var instance: PhoneControlService? = null
        private set

    val connected: StateFlow<Boolean> = on

    /** Set by whoever draws windows over other apps, so that they get out of the way of pictures and touches. */
    @Volatile var ownWindows: OwnWindows? = null

    internal fun connect(service: PhoneControlService) {
        instance = service
        on.value = true
    }

    /** A service that was switched off and on quickly may say goodbye after its successor has arrived. */
    internal fun disconnect(service: PhoneControlService): Boolean {
        if (instance !== service) return false
        instance = null
        on.value = false
        return true
    }
}

interface OwnWindows {
    /** Where they are now, in display pixels, also the ones that let touches through. */
    fun areas(): List<Rect>

    /** Runs [block] while they are neither visible nor touchable. Called from any thread. */
    suspend fun <T> outOfTheWay(block: suspend () -> T): T
}
