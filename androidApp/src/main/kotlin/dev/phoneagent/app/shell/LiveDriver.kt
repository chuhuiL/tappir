package dev.phoneagent.app.shell

import android.accessibilityservice.AccessibilityService
import dev.phoneagent.core.contract.Approved
import dev.phoneagent.core.contract.PhoneDriver
import dev.phoneagent.core.contract.PhoneListener
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Touch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The driver that the safety gate owns. The owner can switch the accessibility service off and on while the app runs,
 * so every call goes to the one that runs now. Before a touch it has the pill step aside.
 */
class LiveDriver(
    service: StateFlow<AccessibilityService?>,
    driverOf: (AccessibilityService) -> PhoneDriver,
    private val overlays: Overlays,
    scope: CoroutineScope,
) : PhoneDriver {
    private val drivers = service.map { it?.let(driverOf) }.stateIn(scope, SharingStarted.Eagerly, service.value?.let(driverOf))
    private val now: PhoneDriver? get() = drivers.value
    private var listener: PhoneListener? = null

    init {
        scope.launch { drivers.collect { it?.listen(listener) } }
    }

    override val platform = Platform.Android

    override suspend fun look(withPicture: Boolean) = checkNotNull(now) { "The accessibility service is off" }.look(withPicture)

    override suspend fun act(approved: Approved): Touch {
        val phone = now ?: return Touch.Refused
        overlays.stepAside(touched(approved.move, approved.element, approved.point))
        return phone.act(approved)
    }

    override suspend fun awaitRest(quietMs: Long, limitMs: Long) = now?.awaitRest(quietMs, limitMs) ?: false

    override fun stop() { now?.stop() }

    override fun apps() = now?.apps().orEmpty()

    override fun pages() = now?.pages().orEmpty()

    override fun listen(listener: PhoneListener?) {
        this.listener = listener
        now?.listen(listener)
    }
}
