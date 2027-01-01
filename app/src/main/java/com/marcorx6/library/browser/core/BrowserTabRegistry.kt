package com.marcorx6.library.browser.core

import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** In-memory tab state owner. WebView instances remain owned by the UI/session layer. */
internal class BrowserTabRegistry(private val maxTabs: Int = 12) {
    data class Tab(
        val id: String = UUID.randomUUID().toString(),
        val url: String = "about:blank",
        val title: String = "",
        val isLoading: Boolean = false,
        val isPrivate: Boolean = false,
        val openerId: String? = null
    )

    sealed interface Result {
        data class Added(val tab: Tab) : Result
        data object LimitReached : Result
    }

    private val lock = Any()
    private val tabs = LinkedHashMap<String, Tab>()
    private val listeners = CopyOnWriteArrayList<(List<Tab>, String?) -> Unit>()
    private var activeId: String? = null

    init { require(maxTabs in 1..64) }

    fun snapshot(): List<Tab> = synchronized(lock) { tabs.values.toList() }
    fun activeTabId(): String? = synchronized(lock) { activeId }

    fun add(isPrivate: Boolean = false, openerId: String? = null): Result {
        val result = synchronized(lock) {
            if (tabs.size >= maxTabs) return@synchronized Result.LimitReached
            val validOpenerId = openerId?.takeIf { it in tabs }
            val tab = Tab(isPrivate = isPrivate, openerId = validOpenerId)
            val rebuilt = LinkedHashMap<String, Tab>()
            tabs.forEach { (id, value) ->
                rebuilt[id] = value
                if (id == openerId) rebuilt[tab.id] = tab
            }
            if (openerId == null || openerId !in tabs) rebuilt[tab.id] = tab
            tabs.clear()
            tabs.putAll(rebuilt)
            activeId = tab.id
            Result.Added(tab)
        }
        publish()
        return result
    }

    fun select(id: String): Boolean {
        val changed = synchronized(lock) {
            if (id !in tabs) false else { activeId = id; true }
        }
        if (changed) publish()
        return changed
    }

    fun update(id: String, url: String? = null, title: String? = null, isLoading: Boolean? = null): Boolean {
        val changed = synchronized(lock) {
            val old = tabs[id] ?: return@synchronized false
            tabs[id] = old.copy(
                url = url ?: old.url,
                title = title ?: old.title,
                isLoading = isLoading ?: old.isLoading
            )
            true
        }
        if (changed) publish()
        return changed
    }

    fun close(id: String): Boolean {
        val changed = synchronized(lock) {
            if (tabs.remove(id) == null) return@synchronized false
            if (activeId == id) activeId = tabs.keys.lastOrNull()
            true
        }
        if (changed) publish()
        return changed
    }

    fun addListener(listener: (List<Tab>, String?) -> Unit) { listeners += listener; listener(snapshot(), activeTabId()) }
    fun removeListener(listener: (List<Tab>, String?) -> Unit) { listeners -= listener }

    private fun publish() {
        val state = snapshot()
        val active = activeTabId()
        listeners.forEach { it(state, active) }
    }
}
