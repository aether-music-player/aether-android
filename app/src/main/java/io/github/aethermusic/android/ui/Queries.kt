package io.github.aethermusic.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import io.github.aethermusic.android.Container
import io.github.aethermusic.android.data.Change
import io.github.aethermusic.android.data.Loaded
import io.github.aethermusic.android.data.describe
import io.github.aethermusic.opensubsonic.SubsonicClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import java.io.IOException

val LocalApp = staticCompositionLocalOf<Container> { error("No app container") }
val LocalNav = staticCompositionLocalOf<NavController> { error("No navigation") }

/** Loads one page's data, and again when it changed on the server or the server came back. */
class QueryModel<T>(app: Container, watch: Set<Change>, private val source: () -> Flow<Loaded<T>>) : ViewModel() {
    private val _state = MutableStateFlow(Loaded<T>(loading = true))
    val state: StateFlow<Loaded<T>> = _state
    private var job: Job? = null

    init {
        reload()
        viewModelScope.launch { app.catalog.changes.collect { if (it in watch) reload() } }
        viewModelScope.launch { app.connectivity.reconnected.collect { reload() } }
    }

    fun reload() {
        job?.cancel()
        job = viewModelScope.launch {
            // What is on screen stays there until there is something newer to show.
            source().collect { _state.value = if (it.data == null) it.copy(data = _state.value.data) else it }
        }
    }
}

class QueryHandle<out T>(val state: Loaded<T>, val reload: () -> Unit) {
    val data: T? get() = state.data
}

/** @param key names the data within this page; it has to change with every parameter of [query]. */
@Composable
fun <T> query(key: String, vararg watch: Change, query: SubsonicClient.() -> SubsonicClient.Query<T>): QueryHandle<T> {
    val app = LocalApp.current
    return flowQuery(key, *watch) { app.catalog.load(app.client.query()) }
}

/** The same for the management API, which has no memory for offline use. */
@Composable
fun <T> apiQuery(key: String, vararg watch: Change, block: suspend Container.() -> T): QueryHandle<T> {
    val app = LocalApp.current
    return flowQuery(key, *watch) {
        flow {
            emit(Loaded(loading = true))
            try {
                emit(Loaded(app.block()))
            } catch (e: IOException) {
                emit(Loaded(error = e.describe()))
            }
        }
    }
}

@Composable
private fun <T> flowQuery(key: String, vararg watch: Change, source: () -> Flow<Loaded<T>>): QueryHandle<T> {
    val app = LocalApp.current
    val model: QueryModel<T> = viewModel(key = key, factory = viewModelFactory { initializer { QueryModel(app, watch.toSet(), source) } })
    val state by model.state.collectAsStateWithLifecycle()
    return QueryHandle(state, model::reload)
}

data class Paged<T>(val items: List<T> = emptyList(), val loading: Boolean = true, val done: Boolean = false, val error: String? = null)

/** A list that grows while the user scrolls. */
class PagedModel<T>(app: Container, watch: Set<Change>, private val pageSize: Int, private val id: (T) -> Any, private val page: suspend (offset: Int) -> List<T>) : ViewModel() {
    private val _state = MutableStateFlow(Paged<T>())
    val state: StateFlow<Paged<T>> = _state
    private var job: Job? = null
    private var offset = 0

    init {
        more()
        viewModelScope.launch { app.catalog.changes.collect { if (it in watch) reload() } }
        viewModelScope.launch { app.connectivity.reconnected.collect { if (_state.value.error != null) more() } }
    }

    fun more() {
        if (job?.isActive == true || _state.value.done) return
        job = viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            try {
                val next = page(offset)
                offset += pageSize
                val s = _state.value
                _state.value = Paged((s.items + next).distinctBy(id), loading = false, done = next.size < pageSize)
            } catch (e: IOException) {
                _state.value = _state.value.copy(loading = false, error = e.describe())
            }
        }
    }

    fun reload() {
        job?.cancel()
        job = null
        offset = 0
        _state.value = _state.value.copy(done = false)
        job = viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            try {
                val first = page(0)
                offset = pageSize
                _state.value = Paged(first.distinctBy(id), loading = false, done = first.size < pageSize)
            } catch (e: IOException) {
                _state.value = _state.value.copy(loading = false, error = e.describe())
            }
        }
    }
}

class PagedHandle<T>(val state: Paged<T>, val more: () -> Unit, val reload: () -> Unit)

@Composable
fun <T> pagedQuery(key: String, pageSize: Int, vararg watch: Change, id: (T) -> Any, page: suspend Container.(offset: Int) -> List<T>): PagedHandle<T> {
    val app = LocalApp.current
    val model: PagedModel<T> = viewModel(key = key, factory = viewModelFactory { initializer { PagedModel(app, watch.toSet(), pageSize, id) { app.page(it) } } })
    val state by model.state.collectAsStateWithLifecycle()
    return PagedHandle(state, model::more, model::reload)
}

/** The feed is shuffled anew twice a day. Offline it stays the one that was loaded last. */
fun Container.discoverySeed(): Long {
    if (!connectivity.isOffline) settings.discoverySeed.value = System.currentTimeMillis() / (12 * 3600 * 1000L)
    return settings.discoverySeed.value
}
