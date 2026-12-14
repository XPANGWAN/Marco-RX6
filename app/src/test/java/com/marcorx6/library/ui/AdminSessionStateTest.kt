package com.marcorx6.library.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AdminSessionStateTest {

    @Test
    fun grantsAccessOnlyForVerifiedAccountAndActiveBlog() {
        val state = AdminSessionState()
        state.setBlogId("blog-1")
        state.grant("account-1", "blog-1")

        assertEquals(true, state.isAuthorized("account-1"))
        assertEquals(false, state.isAuthorized("account-2"))
        assertEquals(false, state.isAuthorized(null))
    }

    @Test
    fun refusesGrantForDifferentOrMissingBlog() {
        val state = AdminSessionState()
        state.setBlogId("blog-1")
        state.grant("account-1", "blog-2")

        assertEquals(false, state.isAuthorized("account-1"))
    }

    @Test
    fun changingBlogAutomaticallyRevokesPreviousGrant() {
        val state = AdminSessionState()
        state.setBlogId("blog-1")
        state.grant("account-1", "blog-1")
        state.setBlogId("blog-2")

        assertEquals("blog-2", state.blogId())
        assertEquals(false, state.isAuthorized("account-1"))
    }

    @Test
    fun clearRevokesPreviouslyGrantedSession() {
        val state = AdminSessionState()
        state.setBlogId("blog-1")
        state.grant("account-1", "blog-1")
        state.clear()

        assertEquals(false, state.isAuthorized("account-1"))
    }
    @Test
    fun restoresVerifiedGrantForSameAccountAndBlogAfterProcessRestart() {
        val firstProcess = AdminSessionState()
        firstProcess.setBlogId("blog-1")
        firstProcess.grant("account-1", "blog-1")

        val restored = AdminSessionState(
            initialBlogId = firstProcess.blogId(),
            initialAuthorizedAccountId = firstProcess.authorizedAccountId(),
            initialAuthorizedBlogId = firstProcess.authorizedBlogId()
        )

        assertEquals(true, restored.isAuthorized("account-1"))
    }

    @Test
    fun restoredGrantDoesNotTransferToAnotherAccountOrBlog() {
        val restored = AdminSessionState(
            initialBlogId = "blog-1",
            initialAuthorizedAccountId = "account-1",
            initialAuthorizedBlogId = "blog-1"
        )

        assertEquals(false, restored.isAuthorized("account-2"))
        restored.setBlogId("blog-2")
        assertEquals(false, restored.isAuthorized("account-1"))
    }

    @Test
    fun refusesPersistedGrantWhenStoredBlogDoesNotMatchActiveBlog() {
        val restored = AdminSessionState(
            initialBlogId = "blog-1",
            initialAuthorizedAccountId = "account-1",
            initialAuthorizedBlogId = "blog-old"
        )

        assertEquals(false, restored.isAuthorized("account-1"))
    }

}
