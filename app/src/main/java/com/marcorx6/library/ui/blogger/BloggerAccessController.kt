package com.marcorx6.library.ui

import java.util.concurrent.Executor

internal class BloggerAccessController(
    private val executor: Executor,
    private val checkAccess: (String) -> Boolean,
    private val currentAccountId: () -> String?,
    private val currentBlogId: () -> String,
    private val setAdmin: (Boolean) -> Unit,
    private val postToUi: (() -> Unit) -> Unit,
    private val refreshUi: () -> Unit,
    private val onDenied: () -> Unit,
    private val onError: (String) -> Unit = {}
) {
    // Prevent an older asynchronous access check from overriding a newer session/blog state.
    private var requestVersion = 0L

    fun refresh(blogId: String, accountId: String?, hasAccount: Boolean) {
        val version = ++requestVersion
        if (!hasAccount || accountId == null || blogId.isBlank()) {
            // Do not erase a persisted grant while Google Sign-In or the Blogger feed
            // is still restoring its state. The grant remains unusable unless its
            // account AND blog match the active identity in AdminSessionState.
            postToUi {
                if (version == requestVersion) refreshUi()
            }
            return
        }

        // A persisted grant is already bound to the active Google account and blog.
        // Keep it while verifying access; clearing it here would make every cold app
        // start look like a fresh admin login.
        executor.execute {
            val result = try {
                Result.success(checkAccess(blogId))
            } catch (error: Exception) {
                Result.failure(error)
            }
            postToUi {
                if (
                    version == requestVersion &&
                    currentAccountId() == accountId &&
                    currentBlogId() == blogId
                ) {
                    val error = result.exceptionOrNull()
                    if (error != null) {
                        // Network, token-refresh, or service errors are not proof that
                        // the saved Blogger permission was revoked. Preserve the grant.
                        refreshUi()
                        onError(error.message ?: error.javaClass.simpleName)
                    } else {
                        val allowed = result.getOrDefault(false)
                        setAdmin(allowed)
                        refreshUi()
                        if (!allowed) onDenied()
                    }
                }
            }
        }
    }
}
