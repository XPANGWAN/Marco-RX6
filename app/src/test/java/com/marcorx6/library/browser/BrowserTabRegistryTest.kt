package com.marcorx6.library.browser

import com.marcorx6.library.browser.core.BrowserTabRegistry
import org.junit.Assert.*
import org.junit.Test

class BrowserTabRegistryTest {
    @Test fun createsSelectsUpdatesAndClosesTabs() {
        val registry = BrowserTabRegistry(3)
        val first = (registry.add() as BrowserTabRegistry.Result.Added).tab
        val second = (registry.add(openerId = first.id) as BrowserTabRegistry.Result.Added).tab
        assertEquals(2, registry.snapshot().size)
        assertEquals(second.id, registry.activeTabId())
        assertTrue(registry.update(first.id, url = "https://example.com", title = "Example"))
        assertEquals("Example", registry.snapshot().first().title)
        assertTrue(registry.close(second.id))
        assertEquals(first.id, registry.activeTabId())
    }

    @Test fun closingBackgroundTabKeepsCurrentSelection() {
        val registry = BrowserTabRegistry(3)
        val first = (registry.add() as BrowserTabRegistry.Result.Added).tab
        val second = (registry.add() as BrowserTabRegistry.Result.Added).tab
        val third = (registry.add() as BrowserTabRegistry.Result.Added).tab
        assertEquals(third.id, registry.activeTabId())

        assertTrue(registry.close(first.id))
        assertEquals(third.id, registry.activeTabId())
        assertEquals(listOf(second.id, third.id), registry.snapshot().map { it.id })
    }

    @Test fun closingLastTabClearsActiveSelection() {
        val registry = BrowserTabRegistry(1)
        val only = (registry.add() as BrowserTabRegistry.Result.Added).tab
        assertTrue(registry.close(only.id))
        assertTrue(registry.snapshot().isEmpty())
        assertNull(registry.activeTabId())
    }

    @Test fun popupTabIsInsertedImmediatelyAfterItsOpener() {
        val registry = BrowserTabRegistry(4)
        val first = (registry.add() as BrowserTabRegistry.Result.Added).tab
        val second = (registry.add() as BrowserTabRegistry.Result.Added).tab
        val popup = (registry.add(openerId = first.id) as BrowserTabRegistry.Result.Added).tab

        assertEquals(listOf(first.id, popup.id, second.id), registry.snapshot().map { it.id })
        assertEquals(popup.id, registry.activeTabId())
        assertEquals(first.id, popup.openerId)
    }

    @Test fun rejectedTabAtCapacityDoesNotChangeActiveTabOrSnapshot() {
        val registry = BrowserTabRegistry(1)
        val only = (registry.add() as BrowserTabRegistry.Result.Added).tab
        val before = registry.snapshot()

        assertEquals(BrowserTabRegistry.Result.LimitReached, registry.add(openerId = only.id))
        assertEquals(before, registry.snapshot())
        assertEquals(only.id, registry.activeTabId())
    }

    @Test fun enforcesTabLimit() {
        val registry = BrowserTabRegistry(1)
        assertTrue(registry.add() is BrowserTabRegistry.Result.Added)
        assertEquals(BrowserTabRegistry.Result.LimitReached, registry.add())
    }
}
