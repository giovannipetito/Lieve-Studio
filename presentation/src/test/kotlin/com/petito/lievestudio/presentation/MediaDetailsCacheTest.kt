package com.petito.lievestudio.presentation

import com.petito.lievestudio.application.dates.ReadMediaDetails
import com.petito.lievestudio.application.port.MetadataReader
import com.petito.lievestudio.application.port.MetadataSnapshot
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.presentation.common.MediaDetailsCache
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class MediaDetailsCacheTest {
    /** Se chi legge viene annullato, chi aspettava la stessa lettura la ripete invece di restare bloccato. */
    @Test
    fun cancelledReadIsRepeatedForWhoWaits() = runTest {
        var reads = 0
        val reader = object : MetadataReader {
            override suspend fun read(files: List<Path>): Map<Path, MetadataSnapshot> {
                if (++reads == 1) awaitCancellation()
                return files.associateWith { MetadataSnapshot(emptyList(), null, null, null, null) }
            }
        }
        val item = MediaItem(MediaId("1"), "1.jpg", MediaKind.PHOTO, 1, null, Instant.EPOCH, null)
        val snapshot = FolderSnapshot(1, Path.of("/foto"), 1, listOf(item), emptyList(), setOf("1.jpg"), true, true)
        val cache = MediaDetailsCache(ReadMediaDetails(reader))

        val first = launch { cache.get(snapshot) }
        runCurrent()
        val second = async { cache.get(snapshot) }
        runCurrent()
        first.cancelAndJoin()
        assertEquals(setOf(snapshot.pathOf(item)), second.await().keys)
        assertEquals(second.await(), cache.peek(snapshot))
        assertEquals(2, reads)
    }
}
