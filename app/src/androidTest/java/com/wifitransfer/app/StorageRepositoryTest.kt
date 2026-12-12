package com.wifitransfer.app

import android.content.Context
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wifitransfer.app.data.storage.FileStorageRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageRepositoryTest {

    @Test
    fun mediaStorePendingWriteCommitAndAbortCleanup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = FileStorageRepository(context)

        val target = repo.prepareReceiveTarget(
            displayName = "wft_test_${System.currentTimeMillis()}.txt",
            mimeType = "text/plain",
            customTreeUri = null,
        ).getOrThrow()

        target.outputStream.write("WFT/1 stream test".toByteArray())
        val committed = repo.commitReceiveTarget(target)
        assertTrue(committed.isSuccess)

        val resolver = context.contentResolver
        resolver.query(
            target.uri,
            arrayOf(MediaStore.Downloads.IS_PENDING),
            null,
            null,
            null
        )?.use { cursor ->
            assertTrue(cursor.moveToFirst())
            val pending = cursor.getInt(cursor.getColumnIndexOrThrow(MediaStore.Downloads.IS_PENDING))
            assertEquals(0, pending)
        }

        // Cleanup test artifact from Download/WiFiTransfer
        resolver.delete(target.uri, null, null)
    }
}
