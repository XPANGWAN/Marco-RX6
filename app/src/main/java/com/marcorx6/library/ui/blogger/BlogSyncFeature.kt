package com.marcorx6.library.ui

import android.content.Context
import com.marcorx6.library.data.Game
import com.marcorx6.library.data.LinkUpdateRepository
import com.marcorx6.library.network.BloggerFeedClient
import java.util.concurrent.Executor

/** Composes Blogger feed retrieval, merge, access refresh, and library refresh. */
internal class BlogSyncFeature(
    context: Context,
    executor: Executor,
    isSyncing: () -> Boolean,
    setSyncing: (Boolean) -> Unit,
    feedUrl: String,
    postToUi: (() -> Unit) -> Unit,
    merge: (List<Game>) -> Pair<Int, Int>,
    setBlogId: (String) -> Unit,
    refreshAccess: () -> Unit,
    renderGames: () -> Unit,
    translate: (String) -> String
) {
    private val linkUpdates = LinkUpdateRepository()

    private val controller = BlogSyncController(
        context = context,
        executor = executor,
        isSyncing = isSyncing,
        setSyncing = setSyncing,
        fetch = { onBatch ->
            linkUpdates.beginSync()
            BloggerFeedClient(feedUrl).fetchProgressively { blogId, games ->
                onBatch(blogId, linkUpdates.enrich(games))
            }.blogId
        },
        postToUi = postToUi,
        merge = merge,
        setBlogId = setBlogId,
        refreshAccess = refreshAccess,
        renderGames = renderGames,
        translate = translate
    )

    fun sync(showResult: Boolean) = controller.sync(showResult)
}
