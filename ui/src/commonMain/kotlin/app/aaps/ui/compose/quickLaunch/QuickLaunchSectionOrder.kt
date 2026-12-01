package app.aaps.ui.compose.quickLaunch

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.ui.compose.reorderActions
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

private val orderSerializer = ListSerializer(String.serializer())

@Composable
internal fun orderedQuickLaunchSection(
    preference: StringNonKey,
    ids: List<String>,
    content: @Composable (List<String>, @Composable (String) -> Modifier) -> Unit
) {
    if (!LocalLargeQuickLaunchScreen.current || ids.size < 2) {
        content(ids) { Modifier }
        return
    }
    val preferences = LocalPreferences.current
    val encoded by preferences.observe(preference).collectAsStateWithLifecycle()
    val saved = remember(encoded) { decodeOrder(encoded) }
    val ordered = remember(ids, saved) { (saved.filter { it in ids } + ids).distinct() }
    val bounds = remember(ids) { mutableMapOf<String, Rect>() }
    fun move(from: Int, to: Int) {
        if (from == to || from !in ordered.indices || to !in ordered.indices) return
        val reordered = ordered.toMutableList().apply { add(to, removeAt(from)) }
        // Preserve the order of items in other sections and items currently hidden by permissions.
        saveSectionOrder(preferences, preference, reordered)
    }
    content(ordered) { id ->
        val moveActions = reorderActions(ordered.indexOf(id), ordered.lastIndex, ::move)
        Modifier
            .onGloballyPositioned { bounds[id] = it.boundsInRoot() }
            .pointerInput(id, ordered) {
                var point = Offset.Zero
                detectDragGesturesAfterLongPress(
                    onDragStart = { local -> point = (bounds[id]?.topLeft ?: Offset.Zero) + local },
                    onDragEnd = {
                        val destination = ordered.indexOfFirst { bounds[it]?.contains(point) == true }
                        move(ordered.indexOf(id), destination)
                    }
                ) { change, amount ->
                    change.consume()
                    point += amount
                }
            }
            .semantics { customActions = moveActions }
    }
}

internal fun decodeOrder(encoded: String): List<String> =
    runCatching { Json.decodeFromString(orderSerializer, encoded) }.getOrDefault(emptyList())


internal fun saveSectionOrder(preferences: Preferences, key: StringNonKey, order: List<String>) {
    val latest = decodeOrder(preferences.get(key))
    val merged = latest.filterNot { it in order } + order
    preferences.put(key, Json.encodeToString(orderSerializer, merged))
}
