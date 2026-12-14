package com.marcorx6.library.ui

/**
 * Single authority for the currently verified Blogger administrator session.
 *
 * The verified grant can be restored across process restarts, but remains bound to
 * both the Google account and the active Blogger blog. The caller persists these
 * identifiers only after a successful Blogger write-access check.
 */
internal class AdminSessionState(
    initialBlogId: String = "",
    initialAuthorizedAccountId: String? = null,
    initialAuthorizedBlogId: String? = null
) {
    private var activeBlogId: String = initialBlogId
    private var authorizedAccountId: String? = null
    private var authorizedBlogId: String? = null

    init {
        if (
            !initialAuthorizedAccountId.isNullOrBlank() &&
            !initialAuthorizedBlogId.isNullOrBlank() &&
            initialAuthorizedBlogId == initialBlogId &&
            initialBlogId.isNotBlank()
        ) {
            authorizedAccountId = initialAuthorizedAccountId
            authorizedBlogId = initialAuthorizedBlogId
        }
    }

    @Synchronized
    fun blogId(): String = activeBlogId

    @Synchronized
    fun setBlogId(value: String) {
        if (activeBlogId != value) {
            activeBlogId = value
            clear()
        }
    }

    @Synchronized
    fun grant(accountId: String?, blogId: String?) {
        if (accountId.isNullOrBlank() || blogId.isNullOrBlank() || blogId != activeBlogId) {
            clear()
            return
        }
        authorizedAccountId = accountId
        authorizedBlogId = blogId
    }

    @Synchronized
    fun isAuthorized(accountId: String?): Boolean =
        !accountId.isNullOrBlank() &&
            authorizedAccountId == accountId &&
            authorizedBlogId == activeBlogId &&
            activeBlogId.isNotBlank()

    @Synchronized
    fun authorizedAccountId(): String? = authorizedAccountId

    @Synchronized
    fun authorizedBlogId(): String? = authorizedBlogId

    @Synchronized
    fun clear() {
        authorizedAccountId = null
        authorizedBlogId = null
    }
}
