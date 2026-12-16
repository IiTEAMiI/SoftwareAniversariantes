package dev.ismeraldo.audiomixer.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.ismeraldo.audiomixer.model.RouteCodec
import dev.ismeraldo.audiomixer.model.SavedRoute
import dev.ismeraldo.audiomixer.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.mixerDataStore by preferencesDataStore(name = "mixer")

class RouteStore(context: Context) {
    private val app = context.applicationContext
    private val routesKey = stringSetPreferencesKey("routes")
    private val themeKey = stringPreferencesKey("theme")

    val routes: Flow<List<SavedRoute>> = app.mixerDataStore.data.map { prefs ->
        prefs[routesKey].orEmpty().mapNotNull { RouteCodec.decode(it) }
    }

    val theme: Flow<ThemeMode> = app.mixerDataStore.data.map { prefs ->
        ThemeMode.fromStored(prefs[themeKey])
    }

    suspend fun upsert(route: SavedRoute) {
        app.mixerDataStore.edit { prefs ->
            val next = prefs[routesKey].orEmpty()
                .mapNotNull { RouteCodec.decode(it) }
                .filter { it.packageName != route.packageName }
                .plus(route)
                .map { RouteCodec.encode(it) }
                .toSet()
            prefs[routesKey] = next
        }
    }

    suspend fun remove(packageName: String) {
        app.mixerDataStore.edit { prefs ->
            val next = prefs[routesKey].orEmpty()
                .mapNotNull { RouteCodec.decode(it) }
                .filter { it.packageName != packageName }
                .map { RouteCodec.encode(it) }
                .toSet()
            prefs[routesKey] = next
        }
    }

    suspend fun setTheme(mode: ThemeMode) {
        app.mixerDataStore.edit { prefs ->
            prefs[themeKey] = mode.name
        }
    }
}
