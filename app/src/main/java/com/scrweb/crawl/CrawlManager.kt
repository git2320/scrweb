package com.scrweb.crawl

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Keeps the UI in sync with the foreground crawl service.
 */
object CrawlManager {

    data class State(
        val running: Boolean = false,
        val title: String = "",
        val done: Int = 0,
        val total: Int = 0,
        val assets: Int = 0,
        val bytes: Long = 0,
        val currentUrl: String = "",
        val siteId: String? = null,
        val finishedTick: Int = 0,
        val error: String? = null
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun update(block: (State) -> State) {
        _state.update(block)
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }
}
