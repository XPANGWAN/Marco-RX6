package com.marcorx6.library.ui

import android.content.Context
import com.google.android.gms.auth.api.signin.GoogleSignIn

/** Single feature boundary for Google account operations, verified admin session, and OAuth tokens. */
internal class GoogleAdminFeature(private val context: Context, translate: (String) -> String) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "marco_blogger_session",
        Context.MODE_PRIVATE
    )
    private val sessionState = AdminSessionState(
        initialBlogId = preferences.getString("blog_id", "").orEmpty(),
        initialAuthorizedAccountId = preferences.getString("authorized_account_id", null),
        initialAuthorizedBlogId = preferences.getString("authorized_blog_id", null)
    )

    val accountController = GoogleAccountController(context)
    val tokenProvider = GoogleTokenProvider(context, sessionState, translate)

    var blogId: String
        get() = sessionState.blogId()
        set(value) {
            val previousBlogId = sessionState.blogId()
            sessionState.setBlogId(value)
            preferences.edit().putString("blog_id", value).apply()
            if (previousBlogId != value) clearPersistedAdminGrant()
        }

    var isAdminSession: Boolean
        get() = sessionState.isAuthorized(
            accountId = GoogleSignIn.getLastSignedInAccount(context)?.id
        )
        set(value) {
            if (value) {
                sessionState.grant(
                    accountId = GoogleSignIn.getLastSignedInAccount(context)?.id,
                    blogId = blogId
                )
                val accountId = sessionState.authorizedAccountId()
                val authorizedBlogId = sessionState.authorizedBlogId()
                if (!accountId.isNullOrBlank() && !authorizedBlogId.isNullOrBlank()) {
                    preferences.edit()
                        .putString("authorized_account_id", accountId)
                        .putString("authorized_blog_id", authorizedBlogId)
                        .apply()
                } else {
                    clearPersistedAdminGrant()
                }
            } else {
                sessionState.clear()
                clearPersistedAdminGrant()
            }
        }

    private fun clearPersistedAdminGrant() {
        preferences.edit()
            .remove("authorized_account_id")
            .remove("authorized_blog_id")
            .apply()
    }

    fun driveToken(): String = tokenProvider.driveToken()
}
