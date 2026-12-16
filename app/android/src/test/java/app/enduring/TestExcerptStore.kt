package app.enduring

import android.content.Context

internal suspend fun withTestExcerptStore(context: Context, test: suspend (ExcerptStore) -> Unit) {
    val store = ExcerptStore.open(context)
    try {
        test(store)
    } finally {
        store.close()
    }
}
