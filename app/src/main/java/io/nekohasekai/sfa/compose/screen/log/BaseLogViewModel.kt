package io.nekohasekai.sfa.compose.screen.log

import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.nekohasekai.sfa.compose.util.AnsiColorUtils
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

@OptIn(FlowPreview::class)
abstract class BaseLogViewModel :
    ViewModel(),
    LogViewerViewModel {
    protected val _uiState = MutableStateFlow(LogUiState())
    override val uiState: StateFlow<LogUiState> = _uiState.asStateFlow()

    protected val _autoScrollEnabled = MutableStateFlow(true)
    override val isAtBottom: StateFlow<Boolean> = _autoScrollEnabled.asStateFlow()

    protected val _scrollToBottomTrigger = MutableStateFlow(0)
    override val scrollToBottomTrigger: StateFlow<Int> = _scrollToBottomTrigger.asStateFlow()

    protected val logIdGenerator = AtomicLong(0)
    protected val allLogs = ArrayDeque<LogEntryData>()
    private val displayedLogs = mutableStateListOf<LogEntryData>()
    override val logs: List<LogEntryData> get() = displayedLogs

    private var levelPriority = LogLevel.Default.priority
    private var searchQuery = ""

    init {
        viewModelScope.launch {
            uiState.map { it.searchQuery }
                .distinctUntilChanged()
                .debounce(300)
                .collect { query ->
                    if (query != searchQuery) updateDisplayedLogs()
                }
        }
    }

    override fun toggleSearch() {
        _uiState.update {
            it.copy(
                isSearchActive = !it.isSearchActive,
                searchQuery = if (!it.isSearchActive) it.searchQuery else "",
            )
        }
        updateDisplayedLogs()
    }

    override fun toggleOptionsMenu() {
        _uiState.update { it.copy(isOptionsMenuOpen = !it.isOptionsMenuOpen) }
    }

    override fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    override fun setLogLevel(level: LogLevel) {
        _uiState.update { it.copy(filterLogLevel = level) }
        updateDisplayedLogs()
    }

    override fun setAutoScrollEnabled(enabled: Boolean) {
        _autoScrollEnabled.value = enabled
    }

    override fun scrollToBottom() {
        _autoScrollEnabled.value = true
        _scrollToBottomTrigger.value++
    }

    protected open fun onPausedChanged(paused: Boolean) {}

    protected fun setPaused(paused: Boolean) {
        if (_uiState.value.isPaused == paused) return
        _uiState.update { it.copy(isPaused = paused) }
        onPausedChanged(paused)
    }

    override fun togglePause() {
        setPaused(!_uiState.value.isPaused)
    }

    override fun toggleSelectionMode() {
        if (_uiState.value.isSelectionMode) {
            clearSelection()
        } else {
            _uiState.update { it.copy(isSelectionMode = true) }
            setPaused(true)
        }
    }

    override fun toggleLogSelection(index: Int) {
        val selection = _uiState.value.selectedLogIndices
        val newSelection = if (index in selection) selection - index else selection + index
        if (newSelection.isEmpty()) {
            clearSelection()
        } else {
            _uiState.update { it.copy(selectedLogIndices = newSelection) }
        }
    }

    override fun clearSelection() {
        _uiState.update { it.copy(isSelectionMode = false, selectedLogIndices = emptySet()) }
        setPaused(false)
    }

    override fun getSelectedLogsText(): String {
        val entries = logs
        return _uiState.value.selectedLogIndices
            .sorted()
            .mapNotNull { index ->
                entries.getOrNull(index)?.message?.let { AnsiColorUtils.stripAnsi(it) }
            }
            .joinToString("\n")
    }

    override fun getAllLogsText(): String = logs.joinToString("\n") { AnsiColorUtils.stripAnsi(it.message) }

    private fun matches(log: LogEntryData): Boolean = log.level.priority <= levelPriority &&
        (searchQuery.isEmpty() || log.searchText.contains(searchQuery, ignoreCase = true))

    private fun updateRawLogState() {
        val hasRawLogs = allLogs.isNotEmpty()
        if (_uiState.value.hasRawLogs != hasRawLogs) {
            _uiState.update { it.copy(hasRawLogs = hasRawLogs) }
        }
    }

    protected fun appendLogEntries(entries: List<LogEntryData>, maxLines: Int): Boolean {
        var removed = 0
        while (allLogs.size + entries.size > maxLines) {
            if (allLogs.removeFirst() === displayedLogs.getOrNull(removed)) removed++
        }
        allLogs.addAll(entries)
        updateRawLogState()
        if (removed > 0) displayedLogs.subList(0, removed).clear()
        val added = entries.filter(::matches)
        if (added.isEmpty()) return false
        displayedLogs.addAll(added)
        return true
    }

    protected fun updateDisplayedLogs() {
        updateRawLogState()
        val state = _uiState.value
        levelPriority = if (state.filterLogLevel == LogLevel.Default) state.defaultLogLevel.priority else state.filterLogLevel.priority
        searchQuery = state.searchQuery
        val filtered = allLogs.filter(::matches)
        if (filtered == displayedLogs) return
        displayedLogs.clear()
        displayedLogs.addAll(filtered)
        if (state.isSelectionMode) {
            _uiState.update { it.copy(selectedLogIndices = emptySet()) }
        }
    }
}
