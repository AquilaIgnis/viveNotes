package com.vivenotes.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Dao
interface LocalMetadataDao {

    @Query("SELECT value FROM local_metadata WHERE `key` = :key")
    suspend fun value(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(metadata: LocalMetadataEntity)

    @Query("DELETE FROM local_metadata WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("SELECT `key` FROM local_metadata WHERE `key` LIKE :keyPrefix || '%' LIMIT :limit")
    suspend fun keysWithPrefix(keyPrefix: String, limit: Int): List<String>

    @Query("DELETE FROM local_metadata WHERE `key` LIKE :keyPrefix || '%'")
    suspend fun deleteWithPrefix(keyPrefix: String)

    /**
     * Repoints every value in one key family from one id to another.
     *
     * `HierarchySync.remapPurgedImport` alone, to keep the import remap map transitive: a notebook
     * moved, permanently deleted again and re-imported is moved a second time, and the archive id
     * recorded against the first replacement has to follow.
     */
    @Query(
        "UPDATE local_metadata SET value = :newValue " +
            "WHERE `key` LIKE :keyPrefix || '%' AND value = :oldValue",
    )
    suspend fun repointValues(keyPrefix: String, oldValue: String, newValue: String)
}

/** One row of `sync_entity_states` without the server JSON each row would otherwise load. */
data class SyncEntityKey(val kind: String, val entityId: String)

/** Durable hierarchy-sync bookkeeping. Network DTO mapping stays in `data/sync`. */
@Dao
interface SyncDao {

    @Query("SELECT * FROM sync_state WHERE singleton = 0")
    suspend fun state(): SyncStateEntity?

    @Upsert
    suspend fun putState(state: SyncStateEntity)

    @Query("DELETE FROM sync_state")
    suspend fun clearState()

    @Query("UPDATE sync_state SET applyingRemote = :applying WHERE singleton = 0")
    suspend fun setApplyingRemote(applying: Boolean)

    @Query("UPDATE sync_state SET cursor = :cursor WHERE singleton = 0")
    suspend fun setCursor(cursor: Long)

    @Query("DELETE FROM sync_entity_states")
    suspend fun clearEntityStates()

    @Query("SELECT * FROM sync_entity_states WHERE kind = :kind AND entityId = :entityId")
    suspend fun entityState(kind: String, entityId: String): SyncEntityStateEntity?

    @Upsert
    suspend fun putEntityState(state: SyncEntityStateEntity)

    @Query("DELETE FROM sync_entity_states WHERE kind = :kind AND entityId = :entityId")
    suspend fun deleteEntityState(kind: String, entityId: String)

    /** The version alone, for a caller that has no use for the stored JSON. */
    @Query("SELECT serverVersion FROM sync_entity_states WHERE kind = :kind AND entityId = :entityId")
    suspend fun entityVersion(kind: String, entityId: String): Long?

    /** Everything the server has acknowledged holding, for a reconciliation to compare against. */
    @Query("SELECT kind, entityId FROM sync_entity_states")
    suspend fun entityKeys(): List<SyncEntityKey>

    /**
     * Which of these ids the server has already acknowledged.
     *
     * Read before a flush drops queued work: an entity with a state row has been accepted by the
     * server, so its delete has to travel or it stands there forever.
     */
    @Query("SELECT entityId FROM sync_entity_states WHERE kind = :kind AND entityId IN (:entityIds)")
    suspend fun knownEntityIds(kind: String, entityIds: List<String>): List<String>

    /**
     * Drops the "the server holds this at version N" rows of entities that no longer exist here.
     *
     * The twin of [pruneOrphanedOutbox]: a purge takes a notebook and its subtree away outright, and
     * neither table is joined to the rows it names, so neither goes with the cascade.
     *
     * Blanket rather than scoped to the purged ids, except for attachments. A remote attachment's
     * state doubles as the durable metadata cache used when its row was deliberately not
     * materialized, so keeping it lets a later change materialize the picture without replaying the
     * account. Other orphaned states can only belong to rows removed outright.
     */
    @Query(
        "DELETE FROM sync_entity_states WHERE " +
            "(kind = 'notebook' AND entityId NOT IN (SELECT id FROM notebooks)) OR " +
            "(kind = 'section' AND entityId NOT IN (SELECT id FROM sections)) OR " +
            "(kind = 'page' AND entityId NOT IN (SELECT id FROM pages)) OR " +
            "(kind = 'pageContent' AND entityId NOT IN (SELECT pageId FROM page_content)) OR " +
            "(kind = 'inkStroke' AND entityId NOT IN (SELECT id FROM ink_strokes)) OR " +
            "(kind = 'inkErase' AND entityId NOT IN (SELECT id FROM ink_erases)) OR " +
            "(kind = 'inkMove' AND entityId NOT IN (SELECT id FROM ink_moves))",
    )
    suspend fun pruneOrphanedEntityStates()

    @Query("DELETE FROM sync_outbox")
    suspend fun clearOutbox()

    /**
     * Queued work, parents before children.
     *
     * The `CASE` has to name every kind and match `HierarchySync.SyncKind.rank`. Anything it does
     * not name shares the trailing bucket and is ordered by id, which mixes kinds together — harmless
     * between the three ink kinds, and a batch that pushes a child before its parent the day a kind
     * hangs off another.
     */
    @Query(
        "SELECT * FROM sync_outbox ORDER BY " +
            "CASE kind " +
            "WHEN 'notebook' THEN 0 WHEN 'section' THEN 1 WHEN 'page' THEN 2 " +
            "WHEN 'pageContent' THEN 3 WHEN 'inkStroke' THEN 4 WHEN 'inkErase' THEN 5 " +
            "WHEN 'inkMove' THEN 6 WHEN 'attachment' THEN 7 ELSE 8 END, entityId " +
            "LIMIT :limit",
    )
    suspend fun outbox(limit: Int): List<SyncOutboxEntity>

    @Query("SELECT * FROM sync_outbox WHERE kind = :kind AND entityId = :entityId")
    suspend fun outboxEntry(kind: String, entityId: String): SyncOutboxEntity?

    /**
     * How much is still waiting to reach the server, of any kind.
     *
     * Read by `NotebookCloudArchive` before it deletes anything. Deliberately the whole outbox and
     * not the rows under one notebook: a queued `attachment` names no notebook — its id is a digest —
     * so "nothing under this notebook is dirty" cannot be asked honestly. Zero is the only answer
     * that makes deleting the local copy safe.
     */
    @Query("SELECT COUNT(*) FROM sync_outbox")
    suspend fun outboxSize(): Int

    /**
     * The local half of event-driven sync.
     *
     * Room invalidates this query when a trigger inserts, updates, or removes an outbox row. The
     * foreground sync coordinator only acts on the transition to a non-empty outbox, so a burst of
     * pen strokes or autosaves becomes one drain rather than one network request per row.
     */
    @Query("SELECT COUNT(*) FROM sync_outbox")
    fun observeOutboxSize(): Flow<Int>

    @Query(
        "DELETE FROM sync_outbox WHERE kind = :kind AND entityId = :entityId " +
            "AND generation = :generation",
    )
    suspend fun deleteOutboxGeneration(kind: String, entityId: String, generation: Long): Int

    @Query("DELETE FROM sync_outbox WHERE kind = :kind AND entityId = :entityId")
    suspend fun deleteOutbox(kind: String, entityId: String)

    /**
     * Drops queued work for rows that no longer exist.
     *
     * The outbox holds keys, not copies, and nothing joins it to the tables it names, so a row
     * removed outright rather than tombstoned leaves an entry the next push can only answer with
     * "dirty notebook disappeared". Removing rows and pruning here belong in one transaction.
     */
    @Query(
        "DELETE FROM sync_outbox WHERE " +
            "(kind = 'notebook' AND entityId NOT IN (SELECT id FROM notebooks)) OR " +
            "(kind = 'section' AND entityId NOT IN (SELECT id FROM sections)) OR " +
            "(kind = 'page' AND entityId NOT IN (SELECT id FROM pages)) OR " +
            "(kind = 'pageContent' AND entityId NOT IN (SELECT pageId FROM page_content)) OR " +
            "(kind = 'inkStroke' AND entityId NOT IN (SELECT id FROM ink_strokes)) OR " +
            "(kind = 'inkErase' AND entityId NOT IN (SELECT id FROM ink_erases)) OR " +
            "(kind = 'inkMove' AND entityId NOT IN (SELECT id FROM ink_moves)) OR " +
            "(kind = 'attachment' AND entityId NOT IN (SELECT id FROM attachments))",
    )
    suspend fun pruneOrphanedOutbox()

    @Query(
        "INSERT OR IGNORE INTO sync_outbox(kind, entityId, generation, changedAt) " +
            "SELECT :kind, :entityId, 1, " +
            "CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER)",
    )
    suspend fun enqueueIfAbsent(kind: String, entityId: String)

    @Query(
        "INSERT OR IGNORE INTO sync_outbox(kind, entityId, generation, changedAt) " +
            "SELECT 'notebook', id, 1, updatedAt FROM notebooks",
    )
    suspend fun enqueueAllNotebooks()

    @Query(
        "INSERT OR IGNORE INTO sync_outbox(kind, entityId, generation, changedAt) " +
            "SELECT 'section', id, 1, updatedAt FROM sections",
    )
    suspend fun enqueueAllSections()

    @Query(
        "INSERT OR IGNORE INTO sync_outbox(kind, entityId, generation, changedAt) " +
            "SELECT 'page', id, 1, updatedAt FROM pages",
    )
    suspend fun enqueueAllPages()

    @Query(
        "INSERT OR IGNORE INTO sync_outbox(kind, entityId, generation, changedAt) " +
            "SELECT 'pageContent', pageId, 1, updatedAt FROM page_content",
    )
    suspend fun enqueueAllPageContents()

    // Ink carries no `updatedAt` of its own — under plain OCC it would be a display field nothing
    // reads, maintained by five mutation paths. `COALESCE(deletedAt, createdAt)` is the closest
    // honest answer for the outbox stamp, and the push sends the same value.

    @Query(
        "INSERT OR IGNORE INTO sync_outbox(kind, entityId, generation, changedAt) " +
            "SELECT 'inkStroke', id, 1, COALESCE(deletedAt, createdAt) FROM ink_strokes",
    )
    suspend fun enqueueAllInkStrokes()

    @Query(
        "INSERT OR IGNORE INTO sync_outbox(kind, entityId, generation, changedAt) " +
            "SELECT 'inkErase', id, 1, COALESCE(deletedAt, createdAt) FROM ink_erases",
    )
    suspend fun enqueueAllInkErases()

    @Query(
        "INSERT OR IGNORE INTO sync_outbox(kind, entityId, generation, changedAt) " +
            "SELECT 'inkMove', id, 1, COALESCE(deletedAt, createdAt) FROM ink_moves",
    )
    suspend fun enqueueAllInkMoves()

    /**
     * Queues this device's pictures — metadata rows only; the bytes go up the byte route first.
     *
     * Released pictures are left out. A server this device is only now joining has never held
     * them, and telling it to forget a row it never had would leave a tombstone behind for nothing.
     * `createdAt` is the whole stamp, without the `COALESCE` the ink kinds need, because a live
     * attachment is immutable in every synced field.
     */
    @Query(
        "INSERT OR IGNORE INTO sync_outbox(kind, entityId, generation, changedAt) " +
            "SELECT 'attachment', id, 1, createdAt FROM attachments WHERE releasedAt IS NULL",
    )
    suspend fun enqueueAllAttachments()
}

/** Raw Room projection for the typed recovery model in `data/DeletionRecovery.kt`. */
data class DeletedItemRow(
    val id: String,
    val kind: String,
    val name: String,
    val notebookName: String?,
    val sectionName: String?,
    val deletedAt: Long,
    val sectionCount: Int,
    val pageCount: Int,
)

/**
 * The app-wide soft-delete view.
 *
 * Only the highest deleted ancestor is returned: if a notebook is gone, its section and page rows
 * are implementation detail until it is restored. This makes each row one user action and stops a
 * parent restore from overwriting older child deletion decisions.
 */
@Dao
interface DeletionRecoveryDao {

    @Query(
        """
        SELECT
            n.id AS id,
            'Notebook' AS kind,
            n.name AS name,
            NULL AS notebookName,
            NULL AS sectionName,
            COALESCE(n.deletedAt, 0) AS deletedAt,
            (
                SELECT COUNT(*) FROM sections s
                WHERE s.notebookId = n.id AND s.deletedAt IS NULL
            ) AS sectionCount,
            (
                SELECT COUNT(*) FROM pages p
                JOIN sections s ON s.id = p.sectionId
                WHERE s.notebookId = n.id
                    AND s.deletedAt IS NULL
                    AND p.deletedAt IS NULL
            ) AS pageCount
        FROM notebooks n
        WHERE n.deletedAt IS NOT NULL

        UNION ALL

        SELECT
            s.id AS id,
            'Section' AS kind,
            s.name AS name,
            n.name AS notebookName,
            NULL AS sectionName,
            COALESCE(s.deletedAt, 0) AS deletedAt,
            0 AS sectionCount,
            (
                SELECT COUNT(*) FROM pages p
                WHERE p.sectionId = s.id AND p.deletedAt IS NULL
            ) AS pageCount
        FROM sections s
        JOIN notebooks n ON n.id = s.notebookId
        WHERE s.deletedAt IS NOT NULL AND n.deletedAt IS NULL

        UNION ALL

        SELECT
            p.id AS id,
            'Page' AS kind,
            CASE WHEN p.title = '' THEN 'Untitled page' ELSE p.title END AS name,
            n.name AS notebookName,
            s.name AS sectionName,
            COALESCE(p.deletedAt, 0) AS deletedAt,
            0 AS sectionCount,
            0 AS pageCount
        FROM pages p
        JOIN sections s ON s.id = p.sectionId
        JOIN notebooks n ON n.id = s.notebookId
        WHERE p.deletedAt IS NOT NULL
            AND s.deletedAt IS NULL
            AND n.deletedAt IS NULL

        ORDER BY deletedAt DESC, name
        """,
    )
    fun observeRoots(): Flow<List<DeletedItemRow>>

    @Query(
        "UPDATE notebooks SET deletedAt = NULL, updatedAt = :now " +
            "WHERE id = :id AND deletedAt IS NOT NULL",
    )
    suspend fun restoreNotebook(id: String, now: Long): Int

    @Query(
        "UPDATE sections SET deletedAt = NULL, updatedAt = :now " +
            "WHERE id = :id AND deletedAt IS NOT NULL " +
            "AND EXISTS (SELECT 1 FROM notebooks n " +
            "WHERE n.id = sections.notebookId AND n.deletedAt IS NULL)",
    )
    suspend fun restoreSection(id: String, now: Long): Int

    @Query(
        "UPDATE pages SET deletedAt = NULL, updatedAt = :now " +
            "WHERE id = :id AND deletedAt IS NOT NULL " +
            "AND EXISTS (SELECT 1 FROM sections s JOIN notebooks n ON n.id = s.notebookId " +
            "WHERE s.id = pages.sectionId AND s.deletedAt IS NULL AND n.deletedAt IS NULL)",
    )
    suspend fun restorePage(id: String, now: Long): Int
}

/**
 * The hard-delete half of the recovery policy.
 *
 * Recovery and purge have separate DAOs: the former is user initiated and clears one tombstone,
 * while this is scheduled maintenance and may remove many expired rows at once. Every child table
 * has an `ON DELETE CASCADE` foreign key, so these six parent deletes are the whole operation.
 */
@Dao
interface DeletionPurgeDao {

    // The three ink deletes carry the same outbox guard as the hierarchy ones below, even though no
    // ink kind is queued yet: the row that must never be hard-deleted is one the server has not
    // acknowledged, and the day ink becomes a sync kind is the day this table starts holding those.
    // A guard added with the kind would be a guard that had to be remembered, and the seven-day
    // window is long enough that nobody would notice it missing until deletes stopped propagating.

    @Query(
        "DELETE FROM ink_erases WHERE deletedAt IS NOT NULL AND deletedAt <= :cutoff " +
            "AND NOT EXISTS (SELECT 1 FROM sync_outbox o " +
            "WHERE o.kind = 'inkErase' AND o.entityId = ink_erases.id)",
    )
    suspend fun expiredInkErases(cutoff: Long): Int

    @Query(
        "DELETE FROM ink_moves WHERE deletedAt IS NOT NULL AND deletedAt <= :cutoff " +
            "AND NOT EXISTS (SELECT 1 FROM sync_outbox o " +
            "WHERE o.kind = 'inkMove' AND o.entityId = ink_moves.id)",
    )
    suspend fun expiredInkMoves(cutoff: Long): Int

    @Query(
        "DELETE FROM ink_strokes WHERE deletedAt IS NOT NULL AND deletedAt <= :cutoff " +
            "AND NOT EXISTS (SELECT 1 FROM sync_outbox o " +
            "WHERE o.kind = 'inkStroke' AND o.entityId = ink_strokes.id)",
    )
    suspend fun expiredInkStrokes(cutoff: Long): Int

    @Query(
        "DELETE FROM notebooks WHERE deletedAt IS NOT NULL AND deletedAt <= :cutoff " +
            "AND NOT EXISTS (SELECT 1 FROM sync_outbox o " +
            "WHERE o.kind = 'notebook' AND o.entityId = notebooks.id)",
    )
    suspend fun expiredNotebooks(cutoff: Long): Int

    @Query(
        "DELETE FROM sections WHERE deletedAt IS NOT NULL AND deletedAt <= :cutoff " +
            "AND NOT EXISTS (SELECT 1 FROM sync_outbox o " +
            "WHERE o.kind = 'section' AND o.entityId = sections.id)",
    )
    suspend fun expiredSections(cutoff: Long): Int

    @Query(
        "DELETE FROM pages WHERE deletedAt IS NOT NULL AND deletedAt <= :cutoff " +
            "AND NOT EXISTS (SELECT 1 FROM sync_outbox o " +
            "WHERE o.kind = 'page' AND o.entityId = pages.id)",
    )
    suspend fun expiredPages(cutoff: Long): Int
}

/**
 * One row of the closed-notebook shelf: the notebook, and what it holds.
 *
 * `@Embedded` rather than a flat copy of every column so the screen keeps working on
 * [NotebookEntity]. [contentOnDevice] combines the account-wide `cloudOnlyAt` flag with this
 * installation's deferred-download marker.
 */
data class ClosedNotebook(
    @androidx.room.Embedded val notebook: NotebookEntity,
    val sectionCount: Int,
    val pageCount: Int,
    /** Whether this installation currently holds the page bodies, ink, and picture metadata. */
    val contentOnDevice: Boolean,
)

@Dao
interface NotebookDao {

    /**
     * The rail's tree: live, open notebooks.
     *
     * `closedAt` is account shelf state. The local marker is the second gate: if another device
     * reopens a notebook whose payload this installation deferred, it must not appear in the rail
     * with empty pages before its replay has restored those bytes.
     */
    @Transaction
    @Query(
        "SELECT n.* FROM notebooks n " +
            "WHERE n.deletedAt IS NULL AND n.closedAt IS NULL AND n.cloudOnlyAt IS NULL " +
            "AND NOT EXISTS (SELECT 1 FROM local_metadata m " +
            "WHERE m.`key` = '" + DEFERRED_NOTEBOOK_CONTENT_KEY_PREFIX + "' || n.id) " +
            "ORDER BY n.sortIndex",
    )
    fun observeTree(): Flow<List<NotebookWithSections>>

    @Query("SELECT * FROM notebooks WHERE deletedAt IS NULL ORDER BY sortIndex")
    fun observeAll(): Flow<List<NotebookEntity>>

    /**
     * The shelf, newest first, with what each notebook holds counted in SQL.
     *
     * Counted rather than joined through `@Relation` because neither list is ever rendered — a
     * relation would load every section row of every closed notebook to display two numbers. A
     * cloud-only notebook keeps its sections and pages, so these counts stay truthful after a move.
     */
    @Query(
        """
        SELECT n.*,
            (SELECT COUNT(*) FROM sections s
             WHERE s.notebookId = n.id AND s.deletedAt IS NULL) AS sectionCount,
            (SELECT COUNT(*) FROM pages p
             JOIN sections s2 ON s2.id = p.sectionId
             WHERE s2.notebookId = n.id AND s2.deletedAt IS NULL AND p.deletedAt IS NULL)
                AS pageCount,
            CASE WHEN n.cloudOnlyAt IS NULL AND NOT EXISTS (
                SELECT 1 FROM local_metadata m
                WHERE m.`key` = 'deferredNotebookContent:' || n.id
            ) THEN 1 ELSE 0 END AS contentOnDevice
        FROM notebooks n
        WHERE n.deletedAt IS NULL AND (
            n.closedAt IS NOT NULL OR n.cloudOnlyAt IS NOT NULL OR EXISTS (
                SELECT 1 FROM local_metadata m
                WHERE m.`key` = 'deferredNotebookContent:' || n.id
            )
        )
        ORDER BY COALESCE(n.closedAt, n.cloudOnlyAt, n.updatedAt) DESC
        """,
    )
    fun observeClosed(): Flow<List<ClosedNotebook>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(notebook: NotebookEntity)

    @Upsert
    suspend fun upsert(notebook: NotebookEntity)

    @Query("SELECT * FROM notebooks WHERE id = :id")
    suspend fun byId(id: String): NotebookEntity?

    /** Retires an installation-generated placeholder without hiding its removal from active sync. */
    @Query("UPDATE notebooks SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun retirePlaceholder(id: String, now: Long)

    @Query("UPDATE notebooks SET name = :name, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: String, name: String, now: Long)

    /** Device-local rail disclosure. The repository suppresses sync around this update. */
    @Query("UPDATE notebooks SET expanded = :expanded WHERE id = :id")
    suspend fun setExpanded(id: String, expanded: Boolean)

    /**
     * Puts a notebook on the shelf, or takes it back off.
     *
     * Unlike [setExpanded] this does move `updatedAt`: expansion is a scroll position, while closing
     * is something the owner decided. OCC is settled by the server's version either way, so the
     * clock here is display metadata only.
     */
    @Query("UPDATE notebooks SET closedAt = :closedAt, updatedAt = :now WHERE id = :id")
    suspend fun setClosed(id: String, closedAt: Long?, now: Long)

    /**
     * Records that this notebook's contents now live only on the server, or that they are back.
     *
     * Deliberately separate from [setClosed] and written in its own transaction: the eviction that
     * precedes it must be able to fail without leaving a notebook claiming its bytes are somewhere
     * they are not.
     */
    @Query("UPDATE notebooks SET cloudOnlyAt = :cloudOnlyAt, updatedAt = :now WHERE id = :id")
    suspend fun setCloudOnly(id: String, cloudOnlyAt: Long?, now: Long)

    /** Every notebook the account holds whose bytes are not on this device. */
    @Query("SELECT * FROM notebooks WHERE deletedAt IS NULL AND cloudOnlyAt IS NOT NULL")
    suspend fun cloudOnly(): List<NotebookEntity>

    @Query("UPDATE notebooks SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)

    /**
     * A blank row's delete: the tombstone is written already expired.
     *
     * `deletedAt` one whole retention window in the past is what makes a flush need no marker of its
     * own — Deleted Items never sees it, the purge takes it on its first run, and the push carries
     * the same backdated stamp so every other device flushes it too. `updatedAt` stays at now,
     * because the row really did change now.
     */
    @Query("UPDATE notebooks SET deletedAt = :expiredAt, updatedAt = :now WHERE id = :id")
    suspend fun flush(id: String, expiredAt: Long, now: Long)

    @Query("SELECT COALESCE(MAX(sortIndex), -1) + 1 FROM notebooks")
    suspend fun nextSortIndex(): Int

    @Query("SELECT COUNT(*) FROM notebooks WHERE deletedAt IS NULL")
    suspend fun count(): Int

    /**
     * Removes a notebook outright and, by cascade, its sections, pages and their content.
     *
     * Deliberately not a tombstone. A tombstone is how a row other devices have seen is deleted, and
     * there are two cases where that is the wrong shape: a notebook no server has ever held — the
     * seeded starter [com.vivenotes.data.sync.HierarchySync] discards when joining an account that
     * already has a tree — and a notebook the account erased for good, whose id the server retired.
     */
    @Query("DELETE FROM notebooks WHERE id = :id")
    suspend fun hardDelete(id: String)
}

@Dao
interface SectionDao {

    /** Outright, with everything below by cascade: the account no longer holds these at all. */
    @Query("DELETE FROM sections WHERE id IN (:ids)")
    suspend fun hardDeleteByIds(ids: List<String>)

    @Query("SELECT * FROM sections WHERE notebookId = :notebookId AND deletedAt IS NULL ORDER BY sortIndex")
    fun observeIn(notebookId: String): Flow<List<SectionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(section: SectionEntity)

    @Upsert
    suspend fun upsert(section: SectionEntity)

    @Query("UPDATE sections SET name = :name, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: String, name: String, now: Long)

    /**
     * Moves a whole notebook's sections to another notebook id.
     *
     * Only `HierarchySync.remapPurgedImport` calls this, to carry an imported notebook out from
     * under an id the account retired. Everything below a section is reached by `sectionId` or
     * `pageId`, so this one column is the entire subtree.
     *
     * Must run before the old notebook row is deleted — `sections.notebookId` is `ON DELETE
     * CASCADE`, so dropping it first would take the sections with it.
     */
    @Query("UPDATE sections SET notebookId = :newNotebookId WHERE notebookId = :oldNotebookId")
    suspend fun repointNotebook(oldNotebookId: String, newNotebookId: String)

    @Query("UPDATE sections SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)

    /** A blank section's delete — see [NotebookDao.flush]. */
    @Query("UPDATE sections SET deletedAt = :expiredAt, updatedAt = :now WHERE id = :id")
    suspend fun flush(id: String, expiredAt: Long, now: Long)

    @Query("SELECT COALESCE(MAX(sortIndex), -1) + 1 FROM sections WHERE notebookId = :notebookId")
    suspend fun nextSortIndex(notebookId: String): Int

    /** See [PageDao.setSortIndex] for why this one column moves without touching `updatedAt`. */
    @Query("UPDATE sections SET sortIndex = :sortIndex WHERE id = :id")
    suspend fun setSortIndex(id: String, sortIndex: Int)

    @Query("SELECT * FROM sections WHERE id = :id")
    suspend fun byId(id: String): SectionEntity?

    @Query("SELECT * FROM sections WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<SectionEntity>

    @Query("SELECT * FROM sections WHERE notebookId = :notebookId AND deletedAt IS NULL ORDER BY sortIndex")
    suspend fun inNotebook(notebookId: String): List<SectionEntity>

    /** Transfer reconciliation needs tombstones too: the archive owns the whole notebook state. */
    @Query("SELECT * FROM sections WHERE notebookId = :notebookId ORDER BY sortIndex")
    suspend fun allInNotebook(notebookId: String): List<SectionEntity>
}

@Dao
interface PageDao {

    /** Outright, with everything below by cascade: the account no longer holds these at all. */
    @Query("DELETE FROM pages WHERE id IN (:ids)")
    suspend fun hardDeleteByIds(ids: List<String>)

    @Query("SELECT * FROM pages WHERE sectionId = :sectionId AND deletedAt IS NULL ORDER BY sortIndex")
    fun observeIn(sectionId: String): Flow<List<PageEntity>>

    /** [observeIn] read once, for a reorder that needs the authoritative membership up front. */
    @Query("SELECT * FROM pages WHERE sectionId = :sectionId AND deletedAt IS NULL ORDER BY sortIndex")
    suspend fun inSection(sectionId: String): List<PageEntity>

    @Query("SELECT COUNT(*) FROM pages WHERE sectionId = :sectionId AND deletedAt IS NULL")
    suspend fun countIn(sectionId: String): Int

    @Query("SELECT * FROM pages WHERE id = :id AND deletedAt IS NULL")
    fun observeById(id: String): Flow<PageEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(page: PageEntity)

    @Upsert
    suspend fun upsert(page: PageEntity)

    @Query("SELECT * FROM pages WHERE id = :id")
    suspend fun byId(id: String): PageEntity?

    @Query("SELECT * FROM pages WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<PageEntity>

    @Query("UPDATE pages SET title = :title, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: String, title: String, now: Long)

    @Query("UPDATE pages SET preview = :preview, updatedAt = :now WHERE id = :id")
    suspend fun updatePreview(id: String, preview: String, now: Long)

    @Query("UPDATE pages SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: String, now: Long)

    /** A blank page's delete — see [NotebookDao.flush]. */
    @Query("UPDATE pages SET deletedAt = :expiredAt, updatedAt = :now WHERE id = :id")
    suspend fun flush(id: String, expiredAt: Long, now: Long)

    @Query("SELECT COALESCE(MAX(sortIndex), -1) + 1 FROM pages WHERE sectionId = :sectionId")
    suspend fun nextSortIndex(sectionId: String): Int

    /**
     * Moves a row within its section.
     *
     * `updatedAt` is deliberately left alone, unlike every other write in this DAO: it is the one
     * the list renders as "date modified" and the one `PageSort.Recent` orders by, so bumping it
     * would make a single drag stamp every page in the section "Just now".
     */
    @Query("UPDATE pages SET sortIndex = :sortIndex WHERE id = :id")
    suspend fun setSortIndex(id: String, sortIndex: Int)

    @Query("SELECT * FROM pages WHERE deletedAt IS NULL AND (title LIKE '%' || :query || '%' OR preview LIKE '%' || :query || '%') ORDER BY updatedAt DESC LIMIT 50")
    fun search(query: String): Flow<List<PageEntity>>

    /**
     * Every live page of a notebook, in reading order — the corpus the Content panel searches.
     *
     * Metadata only: `page_content` is a separate table precisely so that listing pages does not
     * drag every document body along, and the search index relies on that to decide which bodies it
     * actually needs.
     */
    @Query(
        "SELECT p.* FROM pages p JOIN sections s ON s.id = p.sectionId " +
            "WHERE s.notebookId = :notebookId AND p.deletedAt IS NULL AND s.deletedAt IS NULL " +
            "ORDER BY s.sortIndex, p.sortIndex",
    )
    suspend fun inNotebook(notebookId: String): List<PageEntity>

    /** Every page row belonging to the notebook, including both page and section tombstones. */
    @Query(
        "SELECT p.* FROM pages p JOIN sections s ON s.id = p.sectionId " +
            "WHERE s.notebookId = :notebookId ORDER BY s.sortIndex, p.sortIndex",
    )
    suspend fun allInNotebook(notebookId: String): List<PageEntity>

    /**
     * Every page row of one section, tombstones included.
     *
     * The tombstones are the reason this is not [inSection]: deciding whether a section can be
     * flushed means asking whether anything under it is still worth recovering, and a deleted page
     * with text in it is exactly that.
     */
    @Query("SELECT * FROM pages WHERE sectionId = :sectionId ORDER BY sortIndex")
    suspend fun allInSection(sectionId: String): List<PageEntity>
}

@Dao
interface PageContentDao {

    /**
     * A body, read in pieces.
     *
     * Android cannot read a row past its 2 MB cursor window, and nothing stops a page growing beyond
     * that: a large paste saves without complaint and would then be unreadable for good. So no query
     * here selects `docJson` whole. Everything that hands out a body goes through this.
     */
    @Transaction
    suspend fun byId(pageId: String): PageContentEntity? = firstPiece(pageId)?.let { assembled(it) }

    /** Keeps an already-open editor in step when sync or import replaces its stored body. */
    fun observeById(pageId: String): Flow<PageContentEntity?> = observeFirstPiece(pageId)
        .distinctUntilChanged()
        .map { first -> first?.let { byIdOrWhole(it) } }

    /** The bodies of named pages, for the search index's incremental rebuild. */
    @Transaction
    suspend fun byIds(pageIds: List<String>): List<PageContentEntity> = pageIds.mapNotNull { byId(it) }

    @Query("$FIRST_PIECE_COLUMNS WHERE pageId = :pageId")
    suspend fun firstPiece(pageId: String): PageContentPiece?

    @Query("$FIRST_PIECE_COLUMNS WHERE pageId = :pageId")
    fun observeFirstPiece(pageId: String): Flow<PageContentPiece?>

    @Query("SELECT substr(docJson, :start, $BODY_PIECE_CHARS) FROM page_content WHERE pageId = :pageId")
    suspend fun laterPiece(pageId: String, start: Int): String

    /**
     * Its size in bytes, the unit a server's limit is stated in. A cast because `length` of text
     * counts characters, and asking this way does not bring the body out of the database.
     */
    @Query("SELECT length(CAST(docJson AS BLOB)) FROM page_content WHERE pageId = :pageId")
    suspend fun byteLength(pageId: String): Int?

    /** One piece is the whole of almost every body, which is why the first comes with the row. */
    private suspend fun assembled(first: PageContentPiece): PageContentEntity {
        if (first.totalChars <= BODY_PIECE_CHARS) return first.asWholeBody(first.piece)
        val body = StringBuilder(first.totalChars).append(first.piece)
        var start = BODY_PIECE_CHARS + 1
        while (start <= first.totalChars) {
            body.append(laterPiece(first.pageId, start))
            start += BODY_PIECE_CHARS
        }
        return first.asWholeBody(body.toString())
    }

    /** The row may have gone or changed since the piece was read, and then the read wins. */
    private suspend fun byIdOrWhole(first: PageContentPiece): PageContentEntity? =
        if (first.totalChars <= BODY_PIECE_CHARS) first.asWholeBody(first.piece) else byId(first.pageId)

    @Upsert
    suspend fun upsert(content: PageContentEntity)

    @Query("DELETE FROM page_content WHERE pageId = :pageId")
    suspend fun delete(pageId: String)

    /**
     * Drops the bodies of named pages, leaving the page rows themselves.
     *
     * Moving a notebook to the cloud evicts the payload and keeps the index, because a `pages` row
     * that stopped existing is a parent a pulled change cannot find, and a pull that cannot place a
     * row never advances its cursor again.
     */
    @Query("DELETE FROM page_content WHERE pageId IN (:pageIds)")
    suspend fun deleteForPages(pageIds: List<String>)

    /**
     * Every stored body that could name a picture.
     *
     * The `LIKE` is the same guard `DocumentPictures.idsIn` applies before decoding: it is a
     * field name of `Outline.Image` and of nothing else, and both codecs write field names as text.
     * Filtering in SQL keeps the eviction's survivor scan proportional to the pages that have
     * pictures on them.
     */
    @Transaction
    suspend fun picturePlacingBodies(): List<PageContentEntity> =
        picturePlacingPageIds().mapNotNull { byId(it) }

    @Query("SELECT pageId FROM page_content WHERE docJson LIKE '%attachmentId%'")
    suspend fun picturePlacingPageIds(): List<String>

    /**
     * Every stored body that could carry a shape or table border, on [picturePlacingBodies]' terms.
     * `AutomaticInkRepair` is the only caller, and the guard keeps its one pass proportional to the
     * pages that have a border on them.
     *
     * A border written before the flag existed has no such key, which is correct: those already
     * decode to null and are what the repair is putting the others back to.
     */
    @Transaction
    suspend fun borderCarryingBodies(): List<PageContentEntity> =
        borderCarryingPageIds().mapNotNull { byId(it) }

    @Query("SELECT pageId FROM page_content WHERE docJson LIKE '%borderFollowsTheme%'")
    suspend fun borderCarryingPageIds(): List<String>
}

/**
 * Characters per piece of a body. SQLite counts a character as one code point, at most four bytes in
 * UTF-8, so even the worst case stays inside the 2 MB cursor window with the rest of the row.
 */
const val BODY_PIECE_CHARS = 400_000

private const val FIRST_PIECE_COLUMNS =
    "SELECT pageId, updatedAt, format, length(docJson) AS totalChars, " +
        "substr(docJson, 1, $BODY_PIECE_CHARS) AS piece FROM page_content"

/** A `page_content` row with the start of its body and how long the whole of it is. */
data class PageContentPiece(
    val pageId: String,
    val updatedAt: Long,
    val format: String,
    val totalChars: Int,
    val piece: String,
) {
    fun asWholeBody(docJson: String) = PageContentEntity(pageId, docJson, updatedAt, format)
}

@Dao
interface PageRevisionDao {

    @Insert
    suspend fun insert(revision: PageRevisionEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(revision: PageRevisionEntity): Long

    @Query("SELECT * FROM page_revisions WHERE id IN (:ids)")
    suspend fun byGlobalIds(ids: List<String>): List<PageRevisionEntity>

    @Query("SELECT * FROM page_revisions WHERE pageId IN (:pageIds)")
    suspend fun byPageIds(pageIds: List<String>): List<PageRevisionEntity>

    @Query("SELECT * FROM page_revisions WHERE id = :id AND pageId = :pageId")
    suspend fun byId(pageId: String, id: String): PageRevisionEntity?

    @Query(
        "SELECT id, pageId, createdAt, byteCount + inkByteCount AS byteCount " +
            "FROM page_revisions " +
            "WHERE pageId = :pageId ORDER BY createdAt DESC, id DESC",
    )
    suspend fun history(pageId: String): List<PageRevisionSummary>

    @Query("SELECT MAX(createdAt) FROM page_revisions WHERE pageId = :pageId")
    suspend fun newestTimestamp(pageId: String): Long?

    /**
     * How many saved versions these pages hold, for the blank test in `NotesRepository`.
     *
     * A count rather than a read of the payloads: they are gzipped, and the question is only whether
     * a page has a history at all.
     */
    @Query("SELECT COUNT(*) FROM page_revisions WHERE pageId IN (:pageIds)")
    suspend fun countForPages(pageIds: List<String>): Int

    /** Exact-content candidates used to keep restore toggles from cloning the same checkpoints. */
    @Query(
        "SELECT * FROM page_revisions WHERE pageId = :pageId AND format = :format " +
            "AND byteCount = :byteCount AND sha256 = :sha256 AND inkFormat = :inkFormat " +
            "AND inkByteCount = :inkByteCount AND inkSha256 = :inkSha256 " +
            "ORDER BY createdAt DESC, id DESC",
    )
    suspend fun matchingContent(
        pageId: String,
        format: String,
        byteCount: Int,
        sha256: String,
        inkFormat: String,
        inkByteCount: Int,
        inkSha256: String,
    ): List<PageRevisionEntity>

    @Query("DELETE FROM page_revisions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    /** Saved versions written before `pictureIds` existed, a bounded batch at a time. */
    @Query("SELECT * FROM page_revisions WHERE pictureIds IS NULL LIMIT :limit")
    suspend fun unindexed(limit: Int): List<PageRevisionEntity>

    @Query("UPDATE page_revisions SET pictureIds = :pictureIds WHERE id = :id")
    suspend fun setPictureIds(id: String, pictureIds: String)

    @Query("SELECT COUNT(*) FROM page_revisions WHERE pictureIds IS NULL")
    suspend fun unindexedCount(): Int

    /** Every indexed version's pictures, in `DocumentPictures.encode` form; empty lists skipped. */
    @Query("SELECT pictureIds FROM page_revisions WHERE pictureIds IS NOT NULL AND pictureIds != ''")
    suspend fun indexedPictureIds(): List<String>

    /**
     * Drops every saved version of the named pages.
     *
     * Version history is device-local — `page_revisions` is not a sync kind — so a notebook moved to
     * the cloud loses it and does not get it back. The server holds current state, and uploading
     * history would be a different feature.
     */
    @Query("DELETE FROM page_revisions WHERE pageId IN (:pageIds)")
    suspend fun deleteForPages(pageIds: List<String>)

    @Query(
        "DELETE FROM page_revisions WHERE pageId = :pageId AND id NOT IN " +
            "(SELECT id FROM page_revisions WHERE pageId = :pageId " +
            "ORDER BY createdAt DESC, id DESC LIMIT :keep)",
    )
    suspend fun trimToNewest(pageId: String, keep: Int)
}

@Dao
interface InkStrokeDao {

    /**
     * Removes these pages' rows outright, for `NotebookCloudArchive`.
     *
     * Not a tombstone: a tombstone asks the server to forget them, and moving a notebook to the
     * cloud asks it to be the one thing that remembers. Erase and move targets go with their
     * operation by foreign key.
     */
    @Query("DELETE FROM ink_strokes WHERE pageId IN (:pageIds)")
    suspend fun deleteForPages(pageIds: List<String>)

    @Query("DELETE FROM ink_strokes WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    /** Tombstones included: the question is whether any ink row is still stored for these pages. */
    @Query("SELECT COUNT(*) FROM ink_strokes WHERE pageId IN (:pageIds)")
    suspend fun countForPages(pageIds: List<String>): Int

    /**
     * A page's live ink, in draw order. Tombstones are excluded, never removed.
     *
     * `seq` alone is not a total order: two devices drawing offline allocate the same value, and
     * SQLite would settle the tie by rowid, which differs per device. `id` is the tiebreak the erase
     * and move streams already use. See [InkStrokeEntity.seq].
     */
    @Query(
        "SELECT * FROM ink_strokes WHERE pageId = :pageId AND deletedAt IS NULL ORDER BY seq, id",
    )
    suspend fun byPage(pageId: String): List<InkStrokeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(stroke: InkStrokeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(strokes: List<InkStrokeEntity>)

    @Upsert
    suspend fun upsert(strokes: List<InkStrokeEntity>)

    @Query("SELECT * FROM ink_strokes WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<InkStrokeEntity>

    @Query("UPDATE ink_strokes SET deletedAt = :now WHERE id IN (:ids)")
    suspend fun softDelete(ids: List<String>, now: Long)

    @Query("UPDATE ink_strokes SET deletedAt = NULL WHERE id IN (:ids)")
    suspend fun restore(ids: List<String>)

    @Query("SELECT DISTINCT pageId FROM ink_strokes WHERE id IN (:ids)")
    suspend fun pageIdsFor(ids: List<String>): List<String>

    @Query(
        "UPDATE ink_strokes SET deletedAt = :now " +
            "WHERE pageId = :pageId AND deletedAt IS NULL",
    )
    suspend fun softDeletePage(pageId: String, now: Long)

    @Query(
        "UPDATE ink_strokes SET deletedAt = NULL, colorArgb = :colorArgb, " +
            "colorFollowsTheme = :followsTheme, groupId = :groupId " +
            "WHERE pageId = :pageId AND id = :id",
    )
    suspend fun restoreSnapshotState(
        pageId: String,
        id: String,
        colorArgb: Int,
        followsTheme: Boolean?,
        groupId: String?,
    )

    /**
     * Sets a stroke's colour and whether it is automatic.
     *
     * Both, because undo has to restore the pair: a recolour writes `followsTheme = false`, and
     * undoing it must put back what the stroke was rather than leaving it deliberate.
     */
    @Query(
        "UPDATE ink_strokes SET colorArgb = :colorArgb, colorFollowsTheme = :followsTheme " +
            "WHERE id = :id",
    )
    suspend fun setColor(id: String, colorArgb: Int, followsTheme: Boolean?)

    @Query("UPDATE ink_strokes SET groupId = :groupId WHERE id = :id")
    suspend fun setGroup(id: String, groupId: String?)

    /**
     * Forgets the intent behind a stroke recorded as deliberately pure white or black, so that it
     * follows the canvas again — `AutomaticInkRepair` is the only caller.
     *
     * The two colours are bound rather than written into the SQL so they are the same two constants
     * [com.vivenotes.data.automaticColorOr] infers from.
     */
    @Query(
        "UPDATE ink_strokes SET colorFollowsTheme = NULL " +
            "WHERE colorFollowsTheme = 0 AND colorArgb IN (:light, :dark)",
    )
    suspend fun clearChosenAutomaticInk(light: Int, dark: Int): Int

    /**
     * The next draw-order value for a page — the allocator for [InkStrokeEntity.seq].
     *
     * Deliberately over every row of the page, tombstones and pulled rows included: that makes it
     * `max(local, incoming) + 1` rather than a count. It runs on every stroke commit, which is why
     * `(pageId, seq, id)` exists — the maximum of an equality-constrained prefix is one seek.
     */
    @Query("SELECT COALESCE(MAX(seq), -1) + 1 FROM ink_strokes WHERE pageId = :pageId")
    suspend fun nextSeq(pageId: String): Int
}

@Dao
interface AttachmentDao {

    @Query("SELECT * FROM attachments WHERE id = :id")
    suspend fun byId(id: String): AttachmentEntity?

    @Query("SELECT * FROM attachments WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<AttachmentEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(attachment: AttachmentEntity): Long

    /** Claims a reference. Inserting the same picture twice adds a claim rather than a second copy. */
    @Query("UPDATE attachments SET refCount = refCount + 1 WHERE id = :id")
    suspend fun retain(id: String)

    /** Never below zero: a double release must not make a live attachment look sweepable. */
    @Query("UPDATE attachments SET refCount = MAX(refCount - 1, 0) WHERE id = :id")
    suspend fun release(id: String)

    @Query("SELECT * FROM attachments WHERE refCount <= 0")
    suspend fun unreferenced(): List<AttachmentEntity>

    @Query("SELECT * FROM attachments")
    suspend fun all(): List<AttachmentEntity>

    /** Marks pictures nothing here places any more. Only rows not already released move. */
    @Query("UPDATE attachments SET releasedAt = :releasedAt WHERE id IN (:ids) AND releasedAt IS NULL")
    suspend fun markReleased(ids: List<String>, releasedAt: Long)

    /** Takes back a release: something places the picture again. */
    @Query("UPDATE attachments SET releasedAt = NULL WHERE id IN (:ids)")
    suspend fun markPlaced(ids: List<String>)

    /**
     * Every picture this device knows about, ids only.
     *
     * Read by the sync's download phase, which answers "which bytes am I missing" by asking the
     * filesystem rather than keeping a second table in step with it. A row whose file is absent is
     * the pending download, so there is no queue to lose or drain twice.
     */
    @Query("SELECT id FROM attachments")
    suspend fun allIds(): List<String>

    @Query("DELETE FROM attachments WHERE id = :id AND refCount <= 0")
    suspend fun deleteIfUnreferenced(id: String)

    /**
     * Removes rows regardless of `refCount`, for `HierarchySync.evictToCloud` and the purge.
     *
     * Unconditional on purpose: `refCount` is maintained by the paths that write documents, and a
     * pulled picture arrives at zero, so it cannot be the authority on what is still reachable. Both
     * callers work that out from the documents themselves. `attachment_text` goes by foreign key.
     */
    @Query("DELETE FROM attachments WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)
}

/** The recognized-text cache of [AttachmentTextEntity]. */
@Dao
interface ImageTextDao {

    /**
     * Rows for the pictures a notebook contains.
     *
     * Only `Read` rows carry text, but every status is returned: the caller needs to know that a
     * picture has already been tried, or it will queue it again on the next keystroke.
     *
     * The column list is the point. This runs for every picture in a notebook on every keystroke,
     * and `layout` is left out so its overflow pages are never read.
     */
    @Query(
        "SELECT attachmentId, text, lineCount, confidence, engine, status, durationMs, updatedAt " +
            "FROM attachment_text WHERE attachmentId IN (:attachmentIds)",
    )
    suspend fun byIds(attachmentIds: List<String>): List<AttachmentTextSummary>

    /** The named pictures that have a layout. Only asked about the pictures on the open page. */
    @Query(
        "SELECT attachmentId, text, layout FROM attachment_text " +
            "WHERE attachmentId IN (:attachmentIds) AND layout IS NOT NULL",
    )
    suspend fun layouts(attachmentIds: List<String>): List<AttachmentTextLayoutRow>

    @Upsert
    suspend fun upsert(row: AttachmentTextEntity)

    @Query("SELECT COUNT(*) FROM attachment_text WHERE engine = :engine")
    suspend fun countForEngine(engine: String): Int

    /** Clears the cache. Nothing a user made is in here, so this needs no confirmation beyond the UI's. */
    @Query("DELETE FROM attachment_text")
    suspend fun clear()

    /**
     * Deletes rows whose attachment is gone, and returns how many that was.
     *
     * This must always return zero. The foreign key cascades, so an orphan can only exist if
     * something wrote this table outside Room or deleted an attachment with foreign keys off. One
     * cheap statement per indexing pass, and the difference between believing the cascade fires and
     * knowing it.
     */
    @Query("DELETE FROM attachment_text WHERE attachmentId NOT IN (SELECT id FROM attachments)")
    suspend fun deleteOrphans(): Int
}

/** Narrow change projection: observing it never drags the regions JSON through every search. */
data class InkTextStamp(
    val pageId: String,
    val layoutHash: String,
    val engine: String,
    val status: InkTextStatus,
    val updatedAt: Long,
)

/** Lightweight editor invalidation, including edits to pages with no persisted search reading. */
data class OpenInkStamp(
    val generation: Long,
    val status: InkTextStatus?,
    val engine: String?,
    val layoutHash: String?,
    val updatedAt: Long?,
)

/** The per-page derived handwriting cache. */
@Dao
interface InkTextDao {

    @Query("SELECT * FROM ink_text WHERE pageId IN (:pageIds) AND status != 'Stale'")
    suspend fun byPageIds(pageIds: List<String>): List<InkTextEntity>

    @Query("SELECT * FROM ink_text WHERE pageId = :pageId")
    suspend fun lastReading(pageId: String): InkTextEntity?

    @Query(
        "SELECT COALESCE(g.generation, 0) AS generation, r.status, r.engine, r.layoutHash, r.updatedAt " +
            "FROM (SELECT :pageId AS id) p LEFT JOIN ink_text_generation g ON g.pageId = p.id " +
            "LEFT JOIN ink_text r ON r.pageId = p.id",
    )
    fun observeOpenPage(pageId: String): Flow<OpenInkStamp>

    @Query("UPDATE ink_text SET status = 'Stale' WHERE pageId IN (:pageIds) AND status != 'Stale'")
    suspend fun invalidate(pageIds: Collection<String>)

    @Upsert
    suspend fun upsert(row: InkTextEntity)

    @Query("SELECT COALESCE((SELECT generation FROM ink_text_generation WHERE pageId = :pageId), 0)")
    suspend fun generation(pageId: String): Long

    @Query(
        "INSERT INTO ink_text_generation(pageId, generation) VALUES(:pageId, 1) " +
            "ON CONFLICT(pageId) DO UPDATE SET generation = generation + 1",
    )
    suspend fun bumpGeneration(pageId: String)

    @Query("SELECT COUNT(*) FROM ink_text WHERE engine = :engine AND status != 'Stale'")
    suspend fun countForEngine(engine: String): Int

    @Query("DELETE FROM ink_text WHERE pageId = :pageId")
    suspend fun deleteForPage(pageId: String)

    @Query("DELETE FROM ink_text WHERE pageId IN (:pageIds)")
    suspend fun deleteForPages(pageIds: List<String>)

    @Query("DELETE FROM ink_text")
    suspend fun clear()

    @Query(
        "SELECT pageId, layoutHash, engine, status, updatedAt FROM ink_text WHERE status != 'Stale' ORDER BY pageId",
    )
    fun observeStamps(): Flow<List<InkTextStamp>>
}

@Dao
interface InkEraseDao {

    /**
     * Removes these pages' rows outright, for `NotebookCloudArchive` — not a tombstone, for the
     * reason [InkStrokeDao.deleteForPages] sets out.
     */
    @Query("DELETE FROM ink_erases WHERE pageId IN (:pageIds)")
    suspend fun deleteForPages(pageIds: List<String>)

    @Query("DELETE FROM ink_erases WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Transaction
    @Query("SELECT * FROM ink_erases WHERE pageId = :pageId AND deletedAt IS NULL ORDER BY createdAt, id")
    suspend fun byPage(pageId: String): List<InkEraseWithTargets>

    @Insert
    suspend fun insert(erase: InkEraseEntity)

    @Upsert
    suspend fun upsert(erase: InkEraseEntity)

    @Insert
    suspend fun insertTargets(targets: List<InkEraseTargetEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTargetsIfAbsent(targets: List<InkEraseTargetEntity>)

    @Query("SELECT * FROM ink_erase_targets WHERE eraseId IN (:eraseIds)")
    suspend fun targetsForErases(eraseIds: List<String>): List<InkEraseTargetEntity>

    @Query("DELETE FROM ink_erase_targets WHERE eraseId IN (:eraseIds)")
    suspend fun deleteTargetsForErases(eraseIds: List<String>)

    /**
     * The highest operation time on this page, tombstones included — the seed for the operation
     * clock this device stamps its next erase or lasso with.
     *
     * Deliberately unfiltered, as [InkStrokeDao.nextSeq] is over `seq`. A clock counting only the
     * currently active operations would be reset by the rows it has to sort above: a pulled erase
     * its author has undone still carries the time the author's next operation was numbered from.
     * [byPage] filters for replay, which is a different question from ordering.
     */
    @Query("SELECT MAX(createdAt) FROM ink_erases WHERE pageId = :pageId")
    suspend fun latestCreatedAt(pageId: String): Long?

    @Query("SELECT * FROM ink_erases WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<InkEraseEntity>

    @Query("UPDATE ink_erases SET deletedAt = :deletedAt WHERE id = :id")
    suspend fun setDeletedAt(id: String, deletedAt: Long?)

    @Query("SELECT pageId FROM ink_erases WHERE id = :id")
    suspend fun pageId(id: String): String?

    @Query(
        "UPDATE ink_erases SET deletedAt = :now " +
            "WHERE pageId = :pageId AND deletedAt IS NULL",
    )
    suspend fun softDeletePage(pageId: String, now: Long)

    @Query("UPDATE ink_erases SET deletedAt = NULL WHERE pageId = :pageId AND id IN (:ids)")
    suspend fun restoreSnapshotIds(pageId: String, ids: List<String>)
}

@Dao
interface InkMoveDao {

    /**
     * Removes these pages' rows outright, for `NotebookCloudArchive` — not a tombstone, for the
     * reason [InkStrokeDao.deleteForPages] sets out.
     */
    @Query("DELETE FROM ink_moves WHERE pageId IN (:pageIds)")
    suspend fun deleteForPages(pageIds: List<String>)

    @Query("DELETE FROM ink_moves WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Transaction
    @Query("SELECT * FROM ink_moves WHERE pageId = :pageId AND deletedAt IS NULL ORDER BY createdAt, id")
    suspend fun byPage(pageId: String): List<InkMoveWithTargets>

    @Insert
    suspend fun insert(move: InkMoveEntity)

    @Upsert
    suspend fun upsert(move: InkMoveEntity)

    @Insert
    suspend fun insertTargets(targets: List<InkMoveTargetEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTargetsIfAbsent(targets: List<InkMoveTargetEntity>)

    @Query("SELECT * FROM ink_move_targets WHERE moveId IN (:moveIds)")
    suspend fun targetsForMoves(moveIds: List<String>): List<InkMoveTargetEntity>

    @Query("DELETE FROM ink_move_targets WHERE moveId IN (:moveIds)")
    suspend fun deleteTargetsForMoves(moveIds: List<String>)

    /** The highest operation time on this page, tombstones included — see [InkEraseDao.latestCreatedAt]. */
    @Query("SELECT MAX(createdAt) FROM ink_moves WHERE pageId = :pageId")
    suspend fun latestCreatedAt(pageId: String): Long?

    @Query("SELECT * FROM ink_moves WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<InkMoveEntity>

    @Query("UPDATE ink_moves SET deletedAt = :deletedAt WHERE id = :id")
    suspend fun setDeletedAt(id: String, deletedAt: Long?)

    @Query("SELECT pageId FROM ink_moves WHERE id = :id")
    suspend fun pageId(id: String): String?

    @Query(
        "UPDATE ink_moves SET deletedAt = :now " +
            "WHERE pageId = :pageId AND deletedAt IS NULL",
    )
    suspend fun softDeletePage(pageId: String, now: Long)

    @Query("UPDATE ink_moves SET deletedAt = NULL WHERE pageId = :pageId AND id IN (:ids)")
    suspend fun restoreSnapshotIds(pageId: String, ids: List<String>)
}
