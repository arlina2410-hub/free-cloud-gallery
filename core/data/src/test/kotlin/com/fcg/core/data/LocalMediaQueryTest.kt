package com.fcg.core.data

import androidx.room.withTransaction
import com.fcg.core.database.FcgDatabase
import com.fcg.core.database.RemoteBackupEntity
import com.fcg.core.database.toEntity
import com.fcg.core.model.HashState
import com.fcg.core.model.IntegrityLevel
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalBackupRelation
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalMediaQuery
import com.fcg.core.model.LocalMediaSort
import com.fcg.core.model.LocalMediaVisibility
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.RemoteBackupStatus
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalMediaQueryTest {
    private lateinit var database: FcgDatabase
    private lateinit var repository: LocalMediaRepository

    @Before
    fun setUp() {
        database = openDatabase()
        repository = LocalMediaRepository(database, MutableClock(1_700_000_000_000L))
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun item(
        id: String,
        name: String,
        mime: String? = "image/jpeg",
        capture: Long? = null,
        modified: Long? = null,
        folderId: String? = "folder-camera",
        folderName: String? = "Camera",
        size: Long = 100,
        hidden: Boolean = false,
        access: LocalAccessState = LocalAccessState.ACCESSIBLE,
        permission: MediaPermissionState = MediaPermissionState.FULL,
    ): LocalMediaItem = LocalMediaItem(
        id = LocalMediaId(id),
        sourceKind = LocalSourceKind.MEDIASTORE,
        sourceIdentity = "mediastore:images:$id",
        contentUri = "content://media/external/images/media/$id",
        accessState = access,
        permissionState = permission,
        displayName = name,
        mimeType = mime,
        sizeBytes = size,
        captureDateMillis = capture,
        dateModifiedMillis = modified,
        hidden = hidden,
        folderId = folderId,
        folderName = folderName,
        lastIndexedAtMillis = 1_700_000_000_000L,
    )

    private suspend fun seed(vararg items: LocalMediaItem) {
        database.withTransaction {
            for (item in items) database.localMediaDao().insert(item.toEntity())
        }
    }

    private suspend fun insertBackup(
        backupId: String,
        local: LocalMediaItem,
        status: RemoteBackupStatus = RemoteBackupStatus.CONFIRMED,
        sourceSizeBytes: Long? = local.sizeBytes,
        sourceModified: Long? = local.dateModifiedMillis,
    ) {
        database.remoteBackupDao().insert(
            RemoteBackupEntity(
                id = backupId,
                localMediaId = local.id.value,
                destinationId = "dst_test",
                remotePeerId = "peer-1",
                remoteMessageId = "msg-$backupId",
                remoteFileReference = null,
                remoteFileSizeBytes = null,
                sourceIdentity = local.sourceIdentity,
                originalDisplayName = local.displayName,
                originalMimeType = local.mimeType,
                originalSizeBytes = sourceSizeBytes ?: 0L,
                originalCaptureDateMillis = local.captureDateMillis,
                uploadedAtMillis = 1_700_000_000_000L,
                originalSha256 = null,
                integrityLevel = IntegrityLevel.REMOTE_ACCEPTED,
                integrityDetail = null,
                integrityVerifiedAtMillis = 1_700_000_000_000L,
                status = status,
                confirmedAtMillis = if (status == RemoteBackupStatus.CONFIRMED) 1_700_000_000_000L else null,
                lastVerifiedAtMillis = null,
                sourceSizeBytes = sourceSizeBytes,
                sourceDateModifiedMillis = sourceModified,
                versionGroupId = null,
                previousVersionId = null,
            ),
        )
    }

    @Test
    fun pagedQueryReturnsStableOrderedPagesWithCorrectBoundaries() = runTest {
        seed(
            item("lm_c", "c.jpg", capture = 300L, modified = 3L),
            item("lm_a", "a.jpg", capture = 100L, modified = 1L),
            item("lm_e", "e.jpg", capture = 500L, modified = 5L),
            item("lm_b", "b.jpg", capture = 200L, modified = 2L),
            item("lm_d", "d.jpg", capture = 400L, modified = 4L),
        )

        val page1 = repository.queryPage(LocalMediaQuery(limit = 2, offset = 0))
        val page2 = repository.queryPage(LocalMediaQuery(limit = 2, offset = 2))
        val page3 = repository.queryPage(LocalMediaQuery(limit = 2, offset = 4))
        val page4 = repository.queryPage(LocalMediaQuery(limit = 2, offset = 6))

        assertThat(page1.items.map { it.id.value }).containsExactly("lm_e", "lm_d").inOrder()
        assertThat(page2.items.map { it.id.value }).containsExactly("lm_c", "lm_b").inOrder()
        assertThat(page3.items.map { it.id.value }).containsExactly("lm_a").inOrder()
        assertThat(page1.totalCount).isEqualTo(5)
        assertThat(page1.hasMore).isTrue()
        assertThat(page1.nextOffset).isEqualTo(2)
        assertThat(page2.hasMore).isTrue()
        assertThat(page3.hasMore).isFalse()
        assertThat(page3.nextOffset).isEqualTo(5)
        assertThat(page4.items).isEmpty()
        assertThat(page4.totalCount).isEqualTo(5)
        assertThat(page4.hasMore).isFalse()

        // Repeated queries over unchanged data return the same stable ordering.
        assertThat(repository.queryPage(LocalMediaQuery(limit = 5)).items.map { it.id.value })
            .containsExactly("lm_e", "lm_d", "lm_c", "lm_b", "lm_a").inOrder()
    }

    @Test
    fun identicalDatesUseStableIdTieBreak() = runTest {
        seed(
            item("lm_z", "z.jpg", capture = 100L, modified = 1L),
            item("lm_a", "a.jpg", capture = 100L, modified = 1L),
            item("lm_m", "m.jpg", capture = 100L, modified = 1L),
        )
        val ids = repository.queryPage(LocalMediaQuery(limit = 10)).items.map { it.id.value }
        assertThat(ids).containsExactly("lm_a", "lm_m", "lm_z").inOrder()
    }

    @Test
    fun hiddenVisibilityFiltersExcludeAndIncludeAsRequested() = runTest {
        seed(
            item("lm_visible", "visible.jpg", capture = 200L, modified = 2L),
            item("lm_hidden", "hidden.jpg", capture = 300L, modified = 3L, hidden = true),
        )
        val visible = repository.queryPage(LocalMediaQuery())
        val hidden = repository.queryPage(LocalMediaQuery(visibility = LocalMediaVisibility.HIDDEN))
        val all = repository.queryPage(LocalMediaQuery(visibility = LocalMediaVisibility.ALL))

        assertThat(visible.items.map { it.id.value }).containsExactly("lm_visible")
        assertThat(visible.totalCount).isEqualTo(1)
        assertThat(hidden.items.map { it.id.value }).containsExactly("lm_hidden")
        assertThat(all.totalCount).isEqualTo(2)
    }

    @Test
    fun categoryFolderDateAndSearchFiltersCombine() = runTest {
        seed(
            item("lm_photo", "Beach 100% real.jpg", capture = 1_000L, modified = 10L, folderId = "f-cam", folderName = "Camera"),
            item("lm_video", "Beach clip.mp4", mime = "video/mp4", capture = 2_000L, modified = 20L, folderId = "f-cam", folderName = "Camera"),
            item("lm_file", "notes.pdf", mime = "application/pdf", capture = 3_000L, modified = 30L, folderId = "f-docs", folderName = "Documents"),
            item("lm_unknown_folder", "mystery.png", mime = "image/png", modified = 4_000L, folderId = null, folderName = null),
            item("lm_unknown_date", "undated.jpg", capture = null, modified = null, folderId = "f-cam", folderName = "Camera"),
            item("lm_beach_other", "Beach 100X real.jpg", capture = 5_000L, modified = 50L, folderId = "f-cam", folderName = "Camera"),
        )

        assertThat(
            repository.queryPage(LocalMediaQuery(category = MediaCategory.PHOTO)).items.map { it.id.value },
        ).containsExactly("lm_beach_other", "lm_unknown_folder", "lm_photo", "lm_unknown_date").inOrder()
        assertThat(
            repository.queryPage(LocalMediaQuery(category = MediaCategory.VIDEO)).items.map { it.id.value },
        ).containsExactly("lm_video")
        assertThat(
            repository.queryPage(LocalMediaQuery(category = MediaCategory.FILE)).items.map { it.id.value },
        ).containsExactly("lm_file")

        assertThat(
            repository.queryPage(LocalMediaQuery(folderId = "f-cam")).items.map { it.id.value },
        ).containsExactly("lm_beach_other", "lm_video", "lm_photo", "lm_unknown_date").inOrder()
        assertThat(
            repository.queryPage(LocalMediaQuery(unknownFolderOnly = true)).items.map { it.id.value },
        ).containsExactly("lm_unknown_folder")

        // Percent/underscore in search are literal, not SQL wildcards.
        assertThat(
            repository.queryPage(LocalMediaQuery(search = "100%")).items.map { it.id.value },
        ).containsExactly("lm_photo")
        assertThat(
            repository.queryPage(LocalMediaQuery(search = "DOCUMENTS")).items.map { it.id.value },
        ).containsExactly("lm_file")
        assertThat(
            repository.queryPage(LocalMediaQuery(search = "video/mp4")).items.map { it.id.value },
        ).containsExactly("lm_video")
        assertThat(repository.queryPage(LocalMediaQuery(search = "   ")).totalCount).isEqualTo(6)

        assertThat(
            repository.queryPage(LocalMediaQuery(dateFromMillis = 2_000L, dateToMillis = 4_000L)).items
                .map { it.id.value },
        ).containsExactly("lm_unknown_folder", "lm_file", "lm_video").inOrder()
        assertThat(
            repository.queryPage(LocalMediaQuery(unknownDateOnly = true)).items.map { it.id.value },
        ).containsExactly("lm_unknown_date")

        // Filters are combined with AND.
        val combined = repository.queryPage(
            LocalMediaQuery(category = MediaCategory.PHOTO, folderId = "f-cam", search = "beach", dateFromMillis = 4_000L),
        )
        assertThat(combined.items.map { it.id.value }).containsExactly("lm_beach_other")
    }

    @Test
    fun sortOrdersPlaceUnknownDatesLastAndSortNamesCaseInsensitively() = runTest {
        seed(
            item("lm_1", "bravo.jpg", capture = 100L, modified = 1L),
            item("lm_2", "Alpha.jpg", capture = 300L, modified = 3L),
            item("lm_3", "charlie.jpg", capture = null, modified = null),
            item("lm_4", "delta.jpg", capture = 200L, modified = 2L),
        )
        assertThat(
            repository.queryPage(LocalMediaQuery(sort = LocalMediaSort.NEWEST_FIRST)).items.map { it.id.value },
        ).containsExactly("lm_2", "lm_4", "lm_1", "lm_3").inOrder()
        assertThat(
            repository.queryPage(LocalMediaQuery(sort = LocalMediaSort.OLDEST_FIRST)).items.map { it.id.value },
        ).containsExactly("lm_1", "lm_4", "lm_2", "lm_3").inOrder()
        assertThat(
            repository.queryPage(LocalMediaQuery(sort = LocalMediaSort.NAME_ASC)).items.map { it.id.value },
        ).containsExactly("lm_2", "lm_1", "lm_3", "lm_4").inOrder()
        assertThat(
            repository.queryPage(LocalMediaQuery(sort = LocalMediaSort.NAME_DESC)).items.map { it.id.value },
        ).containsExactly("lm_4", "lm_3", "lm_1", "lm_2").inOrder()
    }

    @Test
    fun folderSummariesAggregateVisibleItemsByFolderAndCategory() = runTest {
        seed(
            item("lm_1", "a.jpg", capture = 100L, folderId = "f-cam", folderName = "Camera"),
            item("lm_2", "b.mp4", mime = "video/mp4", capture = 500L, folderId = "f-cam", folderName = "Camera"),
            item("lm_3", "c.jpg", capture = 300L, folderId = "f-cam", folderName = "Camera"),
            item("lm_4", "hidden.jpg", capture = 999L, folderId = "f-cam", folderName = "Camera", hidden = true),
            item("lm_5", "doc.pdf", mime = "application/pdf", modified = 400L, folderId = "f-docs", folderName = "Documents"),
            item("lm_6", "no-folder.jpg", capture = 50L, folderId = null, folderName = null),
            item("lm_7", "blank-folder.jpg", capture = 60L, folderId = "", folderName = ""),
        )

        val folders = repository.folderSummaries()
        assertThat(folders.map { it.folderId }).containsExactly("f-cam", "f-docs", null).inOrder()

        val camera = folders.first { it.folderId == "f-cam" }
        assertThat(camera.folderName).isEqualTo("Camera")
        assertThat(camera.totalCount).isEqualTo(3)
        assertThat(camera.photoCount).isEqualTo(2)
        assertThat(camera.videoCount).isEqualTo(1)
        assertThat(camera.fileCount).isEqualTo(0)
        assertThat(camera.latestDateMillis).isEqualTo(500L)

        val docs = folders.first { it.folderId == "f-docs" }
        assertThat(docs.fileCount).isEqualTo(1)
        assertThat(docs.photoCount).isEqualTo(0)

        val unknown = folders.first { it.folderId == null }
        assertThat(unknown.folderName).isNull()
        assertThat(unknown.totalCount).isEqualTo(2)

        val photosOnly = repository.folderSummaries(MediaCategory.PHOTO)
        assertThat(photosOnly.first { it.folderId == "f-cam" }.totalCount).isEqualTo(2)
        assertThat(photosOnly.none { it.folderId == "f-docs" }).isTrue()
        assertThat(repository.folderSummaries(MediaCategory.FILE).first { it.folderId == "f-docs" }.totalCount).isEqualTo(1)
    }

    @Test
    fun pageWithRelationsMatchesCopyRelationshipPolicy() = runTest {
        val backedUp = item("lm_backed", "backed.jpg", capture = 500L, modified = 50L, size = 100)
        val changed = item("lm_changed", "changed.jpg", capture = 400L, modified = 40L, size = 100)
        val unavailable = item("lm_unavailable", "unavailable.jpg", capture = 300L, modified = 30L)
        val unbacked = item("lm_unbacked", "unbacked.jpg", capture = 200L, modified = 20L)
        seed(backedUp, changed, unavailable, unbacked)
        insertBackup("rb_backed", backedUp, sourceSizeBytes = 100)
        insertBackup("rb_changed", changed, sourceSizeBytes = 999)
        insertBackup("rb_unavailable", unavailable, status = RemoteBackupStatus.REMOTE_UNAVAILABLE)

        val page = repository.queryPageWithRelations(LocalMediaQuery(limit = 10))
        val byId = page.entries.associate { it.item.id.value to it.relation }
        assertThat(byId["lm_backed"]).isEqualTo(LocalBackupRelation.BACKED_UP)
        assertThat(byId["lm_changed"]).isEqualTo(LocalBackupRelation.LOCAL_CHANGED)
        assertThat(byId["lm_unavailable"]).isEqualTo(LocalBackupRelation.REMOTE_UNAVAILABLE)
        assertThat(byId["lm_unbacked"]).isEqualTo(LocalBackupRelation.NOT_BACKED_UP)
        assertThat(page.totalCount).isEqualTo(4)

        val direct = repository.relationsFor(listOf(LocalMediaId("lm_backed"), LocalMediaId("lm_unbacked")))
        assertThat(direct[LocalMediaId("lm_backed")]).isEqualTo(LocalBackupRelation.BACKED_UP)
        assertThat(direct[LocalMediaId("lm_unbacked")]).isEqualTo(LocalBackupRelation.NOT_BACKED_UP)
        assertThat(repository.relationsFor(emptyList())).isEmpty()
    }

    @Test
    fun observePageWithRelationsAndObserveAllRemainCompatible() = runTest {
        val visible = item("lm_a", "a.jpg", capture = 200L, modified = 20L)
        val hidden = item("lm_b", "b.jpg", capture = 100L, modified = 10L, hidden = true)
        seed(visible, hidden)
        insertBackup("rb_a", visible)

        val observed = repository.observePageWithRelations(LocalMediaQuery(limit = 10)).first()
        assertThat(observed.entries.map { it.item.id.value }).containsExactly("lm_a")
        assertThat(observed.entries.single().relation).isEqualTo(LocalBackupRelation.BACKED_UP)

        val observedPage = repository.observePage(LocalMediaQuery(limit = 1, offset = 1, visibility = LocalMediaVisibility.ALL)).first()
        assertThat(observedPage.totalCount).isEqualTo(2)
        assertThat(observedPage.items.map { it.id.value }).containsExactly("lm_b")

        // Existing full-list observation keeps returning hidden rows with no filter change.
        val all = repository.observeAll().first()
        assertThat(all.map { it.id.value }).containsExactly("lm_a", "lm_b")
        assertThat(repository.getById(visible.id)).isEqualTo(visible)

        val folders = repository.observeFolderSummaries().first()
        assertThat(folders.single().totalCount).isEqualTo(1)
    }

    @Test
    fun queryPreservesPermissionAndAccessStatesWithoutFilteringThemOut() = runTest {
        seed(
            item("lm_stale", "stale.jpg", capture = 200L, access = LocalAccessState.STALE, permission = MediaPermissionState.PARTIAL),
            item("lm_missing", "missing.jpg", capture = 100L, access = LocalAccessState.MISSING, permission = MediaPermissionState.DENIED),
        )
        val page = repository.queryPage(LocalMediaQuery())
        assertThat(page.totalCount).isEqualTo(2)
        val stale = page.items.first { it.id.value == "lm_stale" }
        assertThat(stale.accessState).isEqualTo(LocalAccessState.STALE)
        assertThat(stale.permissionState).isEqualTo(MediaPermissionState.PARTIAL)
        assertThat(page.items.first { it.id.value == "lm_missing" }.accessState).isEqualTo(LocalAccessState.MISSING)
    }

    @Test
    fun tenThousandItemFixtureSupportsPagingSortingAndFolderAggregates() = runTest {
        val total = 10_000
        val inserted = System.nanoTime()
        database.withTransaction {
            val dao = database.localMediaDao()
            for (index in 0 until total) {
                val folder = index % 50
                dao.insert(
                    LocalMediaItem(
                        id = LocalMediaId("lm_${index.toString().padStart(5, '0')}"),
                        sourceKind = LocalSourceKind.MEDIASTORE,
                        sourceIdentity = "mediastore:images:bulk:$index",
                        contentUri = "content://media/external/images/media/$index",
                        accessState = LocalAccessState.ACCESSIBLE,
                        permissionState = MediaPermissionState.FULL,
                        displayName = "media-${index.toString().padStart(5, '0')}.jpg",
                        mimeType = if (index % 5 == 0) "video/mp4" else "image/jpeg",
                        sizeBytes = 1_000L + index,
                        captureDateMillis = 1_600_000_000_000L + index * 1_000L,
                        dateModifiedMillis = 1_600_000_000_000L + index * 1_000L,
                        hidden = index % 1000 == 0,
                        folderId = "folder-$folder",
                        folderName = "Folder $folder",
                        lastIndexedAtMillis = 1_700_000_000_000L,
                    ).toEntity(),
                )
            }
        }
        val insertMs = (System.nanoTime() - inserted) / 1_000_000
        val firstPageStart = System.nanoTime()
        val firstPage = repository.queryPage(LocalMediaQuery(limit = 60, offset = 0))
        val firstPageMs = (System.nanoTime() - firstPageStart) / 1_000_000
        val lastPage = repository.queryPage(LocalMediaQuery(limit = 60, offset = 9_930))
        val folders = repository.folderSummaries()
        val namePage = repository.queryPage(LocalMediaQuery(sort = LocalMediaSort.NAME_ASC, limit = 5))
        val searchPage = repository.queryPage(LocalMediaQuery(search = "media-09999", limit = 10))
        println("10k fixture: insert=${insertMs}ms firstPage=${firstPageMs}ms")

        assertThat(firstPage.items).hasSize(60)
        assertThat(firstPage.totalCount).isEqualTo(9_990)
        assertThat(firstPage.hasMore).isTrue()
        assertThat(firstPage.items.first().displayName).isEqualTo("media-09999.jpg")
        assertThat(firstPage.items.last().displayName).isEqualTo("media-09940.jpg")
        assertThat(lastPage.items).hasSize(60)
        assertThat(lastPage.hasMore).isFalse()
        assertThat(folders).hasSize(50)
        assertThat(folders.sumOf { it.totalCount }).isEqualTo(9_990)
        assertThat(namePage.items.first().displayName).isEqualTo("media-00001.jpg")
        assertThat(searchPage.items.map { it.displayName }).containsExactly("media-09999.jpg")
    }
}
