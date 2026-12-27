package com.bscott.glasstv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProduceStateScope
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.bscott.glasstv.data.Diag
import com.bscott.glasstv.data.Smoothness
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.plus

/*
 * Screen work that can't close Halo.
 *
 * An error inside Compose's own LaunchedEffect, produceState or rememberCoroutineScope (a provider
 * sending something odd, the network dropping at the wrong moment) stops the whole interface.
 * Screens use these instead: the error is written to Diagnostics and only that one piece of work
 * stops. CoreTest checks that no screen uses the originals.
 */

internal suspend fun safely(block: suspend () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Diag.unexpected("Screen work on ${Smoothness.screen}", t)
    }
}

/** LaunchedEffect that logs an error instead of closing the app. */
@Composable
internal fun SafeEffect(vararg keys: Any?, block: suspend CoroutineScope.() -> Unit) {
    LaunchedEffect(*keys) { safely { coroutineScope { block() } } }
}

/** produceState that keeps its last value if the work fails. */
@Composable
internal fun <T> safeState(initial: T, vararg keys: Any?, producer: suspend ProduceStateScope<T>.() -> Unit): State<T> =
    produceState(initial, *keys) { safely { producer() } }

/** rememberCoroutineScope whose jobs fail on their own, not together with the whole screen. */
@Composable
internal fun rememberSafeScope(): CoroutineScope {
    val scope = rememberCoroutineScope()
    return remember(scope) { scope + SupervisorJob(scope.coroutineContext[Job]) + Diag.coroutineHandler("Screen work") }
}

/** This list without repeats of the same [key]: two items with one key in a row closes the app. */
internal fun <T, K> List<T>.uniqueBy(key: (T) -> K): List<T> {
    val seen = HashSet<K>(size * 2)
    return if (all { seen.add(key(it)) }) this else distinctBy(key)
}

/**
 * [source] seen through [map], worked out item by item as they come on screen. Films and Series used
 * to build a second list of 73,000 cards (and an index of it) each time they were opened.
 */
internal class MappedList<T, R>(private val source: List<T>, private val map: (T) -> R) : AbstractList<R>(), RandomAccess {
    override val size: Int get() = source.size
    override fun get(index: Int): R = map(source[index])
    override fun equals(other: Any?): Boolean = other is MappedList<*, *> && other.source === source
    override fun hashCode(): Int = System.identityHashCode(source)
}
