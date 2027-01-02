package com.marcorx6.library.data

import android.util.Log
import com.marcorx6.library.AppDiagnostics

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.AggregateField
import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import java.security.MessageDigest

/**
 * Public game engagement data. Views are unique per Firebase UID (including a stable
 * anonymous-install UID); ratings are accepted only from non-anonymous accounts.
 */
internal class GameEngagementRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    data class Summary(
        // Negative counts mean the corresponding server query failed; zero is a real count.
        val views: Long = -1,
        val ratingAverage: Double = 0.0,
        val ratingCount: Long = -1,
        val downloads: Long = -1
    )

    private data class CachedSummary(
        val value: Summary,
        val cachedAt: Long
    )

    private data class SummaryCallback(
        val success: (Summary) -> Unit,
        val failure: (Exception) -> Unit
    )

    private val summaryLock = Any()
    private val summaryCache = LinkedHashMap<String, CachedSummary>()
    private val pendingSummaryCallbacks = mutableMapOf<String, MutableList<SummaryCallback>>()

    private companion object {
        const val SUMMARY_CACHE_TTL_MS = 5L * 60L * 1000L
        const val MAX_CACHED_SUMMARIES = 512
    }

    private fun gameId(game: Game): String {
        val stableGameKey = game.bloggerPostId.trim().takeIf { it.isNotBlank() }
            ?: game.sourcePostUrl.trim().takeIf { it.isNotBlank() }
            ?: game.url.trim().takeIf { it.isNotBlank() }
            ?: game.name.trim().lowercase()
        val identity = listOf(game.platform.trim().uppercase(), stableGameKey).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun gameDocument(game: Game) =
        firestore.collection("gameMetrics").document(gameId(game))

    /** Use server-side aggregation only; never fall back to reading every metric document. */
    private fun countDocuments(query: com.google.firebase.firestore.Query): Task<Long> =
        query.count().get(AggregateSource.SERVER).continueWith { aggregate ->
            if (aggregate.isSuccessful) {
                aggregate.result.count
            } else {
                throw (aggregate.exception ?: IllegalStateException("Firestore count query failed"))
            }
        }

    private fun invalidateSummary(game: Game) {
        synchronized(summaryLock) {
            summaryCache.remove(gameId(game))
        }
    }

    fun recordViewOnce(game: Game): Task<Boolean> {
        val user = auth.currentUser
            ?: return Tasks.forException(IllegalStateException("لا توجد جلسة مستخدم"))
        val view = gameDocument(game).collection("views").document(user.uid)
        return firestore.runTransaction { transaction ->
            val snapshot = transaction.get(view)
            if (snapshot.exists()) {
                false
            } else {
                transaction.set(view, mapOf(
                    "uid" to user.uid,
                    "createdAt" to FieldValue.serverTimestamp()
                ))
                true
            }
        }.addOnSuccessListener { recorded ->
            if (recorded) invalidateSummary(game)
        }
    }

    fun recordDownload(game: Game): Task<Boolean> {
        val user = auth.currentUser
            ?: return Tasks.forException(IllegalStateException("لا توجد جلسة مستخدم"))
        val download = gameDocument(game).collection("downloads").document(user.uid)
        return firestore.runTransaction { transaction ->
            val snapshot = transaction.get(download)
            if (snapshot.exists()) {
                false
            } else {
                transaction.set(download, mapOf(
                    "uid" to user.uid,
                    "createdAt" to FieldValue.serverTimestamp()
                ))
                true
            }
        }.addOnSuccessListener { recorded ->
            if (recorded) invalidateSummary(game)
        }
    }

    fun submitRating(game: Game, rating: Int): Task<Void> {
        val user = auth.currentUser
            ?: return Tasks.forException(IllegalStateException("سجّل الدخول أولاً"))
        if (user.isAnonymous) {
            return Tasks.forException(IllegalStateException("التقييم متاح للمستخدمين المسجلين فقط"))
        }
        if (rating !in 1..5) {
            return Tasks.forException(IllegalArgumentException("التقييم يجب أن يكون بين نجمة و5 نجوم"))
        }
        return gameDocument(game).collection("ratings").document(user.uid).set(
            mapOf(
                "uid" to user.uid,
                "rating" to rating,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).addOnSuccessListener {
            invalidateSummary(game)
        }
    }

    /**
     * Reuses fresh summaries and coalesces simultaneous requests for the same game.
     * The three Firestore reads run in parallel instead of waiting for one another.
     */
    fun loadSummary(game: Game, callback: (Summary) -> Unit, onError: (Exception) -> Unit = {}) {
        val id = gameId(game)
        var cached: Summary? = null
        var shouldStartRequest = false

        synchronized(summaryLock) {
            val entry = summaryCache[id]
            if (entry != null && System.currentTimeMillis() - entry.cachedAt < SUMMARY_CACHE_TTL_MS) {
                cached = entry.value
            } else {
                val waiting = pendingSummaryCallbacks[id]
                if (waiting != null) {
                    waiting.add(SummaryCallback(callback, onError))
                } else {
                    pendingSummaryCallbacks[id] = mutableListOf(SummaryCallback(callback, onError))
                    shouldStartRequest = true
                }
            }
        }

        cached?.let {
            callback(it)
            return
        }
        if (!shouldStartRequest) return

        val root = gameDocument(game)
        // Keep aggregate counts as the normal low-read path. If the aggregate
        // endpoint is rejected or unavailable, count the documents as a fallback.
        // Ratings are read separately because their values are needed for the average.
        val viewsTask = countDocuments(root.collection("views"))
        val ratingCountField = AggregateField.count()
        val ratingAverageField = AggregateField.average("rating")
        val ratingsTask = root.collection("ratings")
            .aggregate(ratingCountField, ratingAverageField)
            .get(AggregateSource.SERVER)
        val downloadsTask = countDocuments(root.collection("downloads"))

        // Complete all reads independently so one failed metric cannot hide the others.
        Tasks.whenAllComplete(viewsTask, ratingsTask, downloadsTask)
            .addOnSuccessListener {
                val previouslyKnownSummary = synchronized(summaryLock) {
                    summaryCache[id]?.value
                }
                var summary = previouslyKnownSummary ?: Summary()
                val allMetricsLoaded = viewsTask.isSuccessful &&
                    ratingsTask.isSuccessful && downloadsTask.isSuccessful

                if (viewsTask.isSuccessful) {
                    summary = summary.copy(views = viewsTask.result)
                } else {
                    val error = viewsTask.exception ?: IllegalStateException("Views query failed")
                    AppDiagnostics.log("WARN", "GameEngagement", "Views query failed for gameId=$id", error)
                }

                if (ratingsTask.isSuccessful) {
                    val ratings = ratingsTask.result
                    summary = summary.copy(
                        ratingAverage = ratings.get(ratingAverageField)?.toDouble() ?: 0.0,
                        ratingCount = ratings.get(ratingCountField)?.toLong() ?: 0L
                    )
                } else {
                    val error = ratingsTask.exception ?: IllegalStateException("Ratings query failed")
                    AppDiagnostics.log("WARN", "GameEngagement", "Ratings query failed for gameId=$id", error)
                }

                if (downloadsTask.isSuccessful) {
                    summary = summary.copy(downloads = downloadsTask.result)
                } else {
                    val error = downloadsTask.exception ?: IllegalStateException("Downloads query failed")
                    AppDiagnostics.log("WARN", "GameEngagement", "Downloads query failed for gameId=$id", error)
                }

                val callbacks = synchronized(summaryLock) {
                    if (allMetricsLoaded) {
                        summaryCache[id] = CachedSummary(summary, System.currentTimeMillis())
                        while (summaryCache.size > MAX_CACHED_SUMMARIES) {
                            val oldestKey = summaryCache.entries.minByOrNull { it.value.cachedAt }?.key
                                ?: break
                            summaryCache.remove(oldestKey)
                        }
                    }
                    pendingSummaryCallbacks.remove(id).orEmpty()
                }

                val anyMetricLoaded = viewsTask.isSuccessful || ratingsTask.isSuccessful || downloadsTask.isSuccessful
                if (anyMetricLoaded || previouslyKnownSummary != null) {
                    AppDiagnostics.log(
                        "DEBUG",
                        "GameEngagement",
                        "Engagement summary loaded views=${summary.views} ratings=${summary.ratingCount} downloads=${summary.downloads} complete=$allMetricsLoaded"
                    )
                    callbacks.forEach { it.success(summary) }
                } else {
                    val error = viewsTask.exception ?: ratingsTask.exception ?: downloadsTask.exception
                        ?: IllegalStateException("All engagement queries failed")
                    callbacks.forEach { it.failure(error) }
                }
            }
            .addOnFailureListener { error ->
                AppDiagnostics.log("WARN", "GameEngagement", "Engagement summary completion failed", error)
                val callbacks = synchronized(summaryLock) {
                    pendingSummaryCallbacks.remove(id).orEmpty()
                }
                callbacks.forEach { it.failure(error) }
            }
    }

    /** Loads only the download counter for ranking shelves, avoiding unrelated views and ratings queries. */
    fun loadDownloadCount(
        game: Game,
        callback: (Long) -> Unit,
        onError: (Exception) -> Unit = {}
    ) {
        val id = gameId(game)
        val cached = synchronized(summaryLock) {
            summaryCache[id]
                ?.takeIf { System.currentTimeMillis() - it.cachedAt < SUMMARY_CACHE_TTL_MS }
                ?.value?.downloads
        }
        if (cached != null) {
            callback(cached)
            return
        }

        countDocuments(gameDocument(game).collection("downloads"))
            .addOnSuccessListener { count ->
                synchronized(summaryLock) {
                    summaryCache[id]?.let { entry ->
                        summaryCache[id] = CachedSummary(
                            entry.value.copy(downloads = count),
                            System.currentTimeMillis()
                        )
                    }
                }
                callback(count)
            }
            .addOnFailureListener(onError)
    }

    data class UserRating(val game: Game, val rating: Int)

    /** Loads this account's ratings in one collection-group request, then maps them
     * back to the locally available game metadata without issuing one read per game.
     */
    fun loadMyRatings(
        games: List<Game>,
        onSuccess: (List<UserRating>) -> Unit,
        onFailure: (Exception) -> Unit = {}
    ) {
        val user = auth.currentUser
        if (user == null || user.isAnonymous) {
            onSuccess(emptyList())
            return
        }
        loadRatingsForUser(user.uid, games, onSuccess, onFailure)
    }

    /** Loads a selected user's public ratings and maps them to known library metadata. */
    fun loadRatingsForUser(
        uid: String,
        games: List<Game>,
        onSuccess: (List<UserRating>) -> Unit,
        onFailure: (Exception) -> Unit = {}
    ) {
        if (uid.isBlank()) {
            onSuccess(emptyList())
            return
        }
        val gamesById = games.associateBy(::gameId)
        firestore.collectionGroup("ratings")
            .whereEqualTo("uid", uid)
            .get()
            .addOnSuccessListener { snapshot ->
                val ratings = snapshot.documents.mapNotNull { document ->
                    val value = document.getLong("rating")?.toInt()?.takeIf { it in 1..5 }
                        ?: return@mapNotNull null
                    val parentGameId = document.reference.parent.parent?.id
                        ?: return@mapNotNull null
                    val game = gamesById[parentGameId] ?: return@mapNotNull null
                    UserRating(game, value)
                }.sortedBy { it.game.name.lowercase() }
                onSuccess(ratings)
            }
            .addOnFailureListener { error ->
                Log.e("GameEngagementRepository", "loadRatingsForUser failed for uid=$uid", error)
                onFailure(error)
            }
    }

    fun loadMyRating(game: Game, callback: (Int?) -> Unit) {
        val user = auth.currentUser
        if (user == null || user.isAnonymous) {
            callback(null)
            return
        }
        gameDocument(game).collection("ratings").document(user.uid).get()
            .addOnSuccessListener { callback(it.getLong("rating")?.toInt()) }
            .addOnFailureListener { callback(null) }
    }

    fun isRegisteredUser(): Boolean = auth.currentUser?.isAnonymous == false
}
