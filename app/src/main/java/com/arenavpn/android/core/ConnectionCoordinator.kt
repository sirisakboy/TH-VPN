package com.arenavpn.android.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Platform-free lifecycle. Engine startup is not evidence that traffic works. */
class ConnectionCoordinator {
    enum class Phase { STARTING, VERIFYING, ACCEPTED, EXHAUSTED, CANCELLED }
    data class Accepted<T, S>(val route: T, val session: S)

    suspend fun <T, S> connect(
        routes: List<T>,
        start: suspend (T, Int) -> S,
        verify: suspend (T, S, Int) -> Unit,
        failed: suspend (T, Int, Exception) -> Unit,
        progress: (Phase, Int, Int) -> Unit = { _, _, _ -> }
    ): Accepted<T, S>? {
        try {
            for ((index, route) in routes.withIndex()) {
                currentCoroutineContext().ensureActive()
                try {
                    progress(Phase.STARTING, index, routes.size)
                    val session = start(route, index)
                    currentCoroutineContext().ensureActive()
                    progress(Phase.VERIFYING, index, routes.size)
                    verify(route, session, index)
                    currentCoroutineContext().ensureActive()
                    progress(Phase.ACCEPTED, index, routes.size)
                    return Accepted(route, session)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { failed(route, index, e) }
            }
            progress(Phase.EXHAUSTED, routes.size, routes.size)
            return null
        } catch (e: CancellationException) {
            // The platform adapter owns native-engine teardown on stop/replacement.
            progress(Phase.CANCELLED, 0, routes.size)
            throw e
        }
    }
}
