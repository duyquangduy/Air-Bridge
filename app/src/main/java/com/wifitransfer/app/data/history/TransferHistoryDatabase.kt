package com.wifitransfer.app.data.history

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "transfer_history")
data class TransferHistoryEntity(
    @PrimaryKey val id: String,
    val direction: String, // SEND or RECEIVE
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val peerName: String,
    val status: String, // SUCCESS or FAILED
    val savedUri: String?,
    val timestampMs: Long,
)

@Dao
interface TransferHistoryDao {
    @Query("SELECT * FROM transfer_history ORDER BY timestampMs DESC")
    fun observeAll(): Flow<List<TransferHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: TransferHistoryEntity)

    @Query("DELETE FROM transfer_history WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM transfer_history")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM transfer_history WHERE timestampMs < :cutoffMs")
    suspend fun countOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM transfer_history WHERE timestampMs < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long): Int
}

@Database(entities = [TransferHistoryEntity::class], version = 1, exportSchema = false)
abstract class TransferHistoryDatabase : RoomDatabase() {
    abstract fun historyDao(): TransferHistoryDao

    companion object {
        fun create(context: Context): TransferHistoryDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                TransferHistoryDatabase::class.java,
                "wifitransfer_history.db"
            ).build()
        }
    }
}

class TransferHistoryRepository(private val dao: TransferHistoryDao) {
    val historyFlow: Flow<List<TransferHistoryEntity>> = dao.observeAll()

    suspend fun record(item: TransferHistoryEntity) = dao.insert(item)

    // Chỉ xóa bản ghi lịch sử cục bộ; không xóa file gốc trên thiết bị.
    suspend fun deleteEntry(id: String) = dao.deleteById(id)

    suspend fun clearHistory() = dao.clearAll()

    suspend fun countOlderThan(cutoffMs: Long): Int = dao.countOlderThan(cutoffMs)

    suspend fun deleteOlderThan(cutoffMs: Long): Int = dao.deleteOlderThan(cutoffMs)
}
