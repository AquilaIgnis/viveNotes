package com.vivenotes.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.io.IOException

private val Context.lastPagePreferences: DataStore<Preferences> by preferencesDataStore("last_page")

/**
 * The page the app opens on at launch: the last one the previous run settled on — kept open for a
 * few seconds or edited — rather than one it only passed through. A device preference, like
 * [ViewSettings]: it never syncs.
 */
data class LastPage(val sectionId: String, val pageId: String)

/** Where [LastPage] is kept between launches. */
interface LastPageStore {
    /** Null when nothing was remembered yet or it cannot be read; the first page opens. */
    suspend fun load(): LastPage?

    suspend fun save(page: LastPage)
}

/**
 * [LastPageStore] in a preferences file of its own: not in Room, so it stays out of sync, and not
 * beside [ViewSettings], so remembering a page never wakes the view settings' readers.
 */
class PreferencesLastPageStore(context: Context) : LastPageStore {

    private val store = context.applicationContext.lastPagePreferences

    override suspend fun load(): LastPage? {
        val prefs = try {
            store.data.first()
        } catch (_: IOException) {
            return null
        }
        // Half a record cannot name a page: the launch opens the first one rather than guessing.
        val section = prefs[SECTION_ID]?.takeIf { it.isNotBlank() } ?: return null
        val page = prefs[PAGE_ID]?.takeIf { it.isNotBlank() } ?: return null
        return LastPage(section, page)
    }

    override suspend fun save(page: LastPage) {
        store.edit {
            it[SECTION_ID] = page.sectionId
            it[PAGE_ID] = page.pageId
        }
    }

    private companion object {
        val SECTION_ID = stringPreferencesKey("section_id")
        val PAGE_ID = stringPreferencesKey("page_id")
    }
}
