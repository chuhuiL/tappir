package app.tappir.control

import android.graphics.Rect
import app.tappir.core.contract.PhoneDriver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The way into this package for the rest of the app. */
object PhoneControl {
    private val service = MutableStateFlow<PhoneControlService?>(null)

    /**
     * The running service, null while the owner has it switched off. It is a [PhoneDriver] and also the context for
     * windows of the type TYPE_ACCESSIBILITY_OVERLAY. Don't keep it: after a restart there is a new one.
     */
    val running: StateFlow<PhoneControlService?> = service

    val instance: PhoneControlService? get() = service.value

    /** Set by whoever draws windows over other apps, so that they get out of the way of pictures and touches. */
    @Volatile var ownWindows: OwnWindows? = null

    internal fun connect(started: PhoneControlService) { service.value = started }

    /** A service that was switched off and on quickly may say goodbye after its successor has arrived. */
    internal fun disconnect(ended: PhoneControlService): Boolean = service.compareAndSet(ended, null)
}

interface OwnWindows {
    /** Where they are now and take touches, in display pixels. Called from any thread. */
    fun areas(): List<Rect>

    /** Where else something of ours would be on a picture: light that lets touches through. Called from any thread. */
    fun lights(): List<Rect> = emptyList()

    /** Runs [block] while they are neither visible nor touchable. Called from any thread. */
    suspend fun <T> outOfTheWay(block: suspend () -> T): T
}
