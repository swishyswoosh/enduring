package app.enduring

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun <T : Any> loadExcerptImage(
    internet: Flow<Boolean>,
    resumed: Flow<Boolean>,
    load: suspend () -> T?,
    show: (T?) -> Unit,
) {
    var attempted = false
    // Subscribe again on resume to pick up connectivity changes made in the background.
    resumed.distinctUntilChanged()
        .flatMapLatest { if (it) internet else flowOf(false) }
        .distinctUntilChanged()
        .conflate()
        .firstOrNull { canRetry ->
            val isRetry = attempted
            if (isRetry && !canRetry) return@firstOrNull false
            attempted = true
            val image = load()
            show(image)
            image != null || isRetry
        }
}
