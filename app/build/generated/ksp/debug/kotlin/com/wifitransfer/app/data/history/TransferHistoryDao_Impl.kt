package com.wifitransfer.app.`data`.history

import androidx.room.EntityInsertAdapter
import androidx.room.RoomDatabase
import androidx.room.coroutines.createFlow
import androidx.room.util.getColumnIndexOrThrow
import androidx.room.util.getTotalChangedRows
import androidx.room.util.performSuspending
import androidx.sqlite.SQLiteStatement
import javax.`annotation`.processing.Generated
import kotlin.Int
import kotlin.Long
import kotlin.String
import kotlin.Suppress
import kotlin.Unit
import kotlin.collections.List
import kotlin.collections.MutableList
import kotlin.collections.mutableListOf
import kotlin.reflect.KClass
import kotlinx.coroutines.flow.Flow

@Generated(value = ["androidx.room.RoomProcessor"])
@Suppress(names = ["UNCHECKED_CAST", "DEPRECATION", "REDUNDANT_PROJECTION", "REMOVAL"])
public class TransferHistoryDao_Impl(
  __db: RoomDatabase,
) : TransferHistoryDao {
  private val __db: RoomDatabase

  private val __insertAdapterOfTransferHistoryEntity: EntityInsertAdapter<TransferHistoryEntity>
  init {
    this.__db = __db
    this.__insertAdapterOfTransferHistoryEntity = object :
        EntityInsertAdapter<TransferHistoryEntity>() {
      protected override fun createQuery(): String =
          "INSERT OR REPLACE INTO `transfer_history` (`id`,`direction`,`fileName`,`sizeBytes`,`mimeType`,`peerName`,`status`,`savedUri`,`timestampMs`) VALUES (?,?,?,?,?,?,?,?,?)"

      protected override fun bind(statement: SQLiteStatement, entity: TransferHistoryEntity) {
        statement.bindText(1, entity.id)
        statement.bindText(2, entity.direction)
        statement.bindText(3, entity.fileName)
        statement.bindLong(4, entity.sizeBytes)
        statement.bindText(5, entity.mimeType)
        statement.bindText(6, entity.peerName)
        statement.bindText(7, entity.status)
        val _tmpSavedUri: String? = entity.savedUri
        if (_tmpSavedUri == null) {
          statement.bindNull(8)
        } else {
          statement.bindText(8, _tmpSavedUri)
        }
        statement.bindLong(9, entity.timestampMs)
      }
    }
  }

  public override suspend fun insert(item: TransferHistoryEntity): Unit = performSuspending(__db,
      false, true) { _connection ->
    __insertAdapterOfTransferHistoryEntity.insert(_connection, item)
  }

  public override fun observeAll(): Flow<List<TransferHistoryEntity>> {
    val _sql: String = "SELECT * FROM transfer_history ORDER BY timestampMs DESC"
    return createFlow(__db, false, arrayOf("transfer_history")) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        val _columnIndexOfId: Int = getColumnIndexOrThrow(_stmt, "id")
        val _columnIndexOfDirection: Int = getColumnIndexOrThrow(_stmt, "direction")
        val _columnIndexOfFileName: Int = getColumnIndexOrThrow(_stmt, "fileName")
        val _columnIndexOfSizeBytes: Int = getColumnIndexOrThrow(_stmt, "sizeBytes")
        val _columnIndexOfMimeType: Int = getColumnIndexOrThrow(_stmt, "mimeType")
        val _columnIndexOfPeerName: Int = getColumnIndexOrThrow(_stmt, "peerName")
        val _columnIndexOfStatus: Int = getColumnIndexOrThrow(_stmt, "status")
        val _columnIndexOfSavedUri: Int = getColumnIndexOrThrow(_stmt, "savedUri")
        val _columnIndexOfTimestampMs: Int = getColumnIndexOrThrow(_stmt, "timestampMs")
        val _result: MutableList<TransferHistoryEntity> = mutableListOf()
        while (_stmt.step()) {
          val _item: TransferHistoryEntity
          val _tmpId: String
          _tmpId = _stmt.getText(_columnIndexOfId)
          val _tmpDirection: String
          _tmpDirection = _stmt.getText(_columnIndexOfDirection)
          val _tmpFileName: String
          _tmpFileName = _stmt.getText(_columnIndexOfFileName)
          val _tmpSizeBytes: Long
          _tmpSizeBytes = _stmt.getLong(_columnIndexOfSizeBytes)
          val _tmpMimeType: String
          _tmpMimeType = _stmt.getText(_columnIndexOfMimeType)
          val _tmpPeerName: String
          _tmpPeerName = _stmt.getText(_columnIndexOfPeerName)
          val _tmpStatus: String
          _tmpStatus = _stmt.getText(_columnIndexOfStatus)
          val _tmpSavedUri: String?
          if (_stmt.isNull(_columnIndexOfSavedUri)) {
            _tmpSavedUri = null
          } else {
            _tmpSavedUri = _stmt.getText(_columnIndexOfSavedUri)
          }
          val _tmpTimestampMs: Long
          _tmpTimestampMs = _stmt.getLong(_columnIndexOfTimestampMs)
          _item =
              TransferHistoryEntity(_tmpId,_tmpDirection,_tmpFileName,_tmpSizeBytes,_tmpMimeType,_tmpPeerName,_tmpStatus,_tmpSavedUri,_tmpTimestampMs)
          _result.add(_item)
        }
        _result
      } finally {
        _stmt.close()
      }
    }
  }

  public override suspend fun countOlderThan(cutoffMs: Long): Int {
    val _sql: String = "SELECT COUNT(*) FROM transfer_history WHERE timestampMs < ?"
    return performSuspending(__db, true, false) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        var _argIndex: Int = 1
        _stmt.bindLong(_argIndex, cutoffMs)
        val _result: Int
        if (_stmt.step()) {
          val _tmp: Int
          _tmp = _stmt.getLong(0).toInt()
          _result = _tmp
        } else {
          _result = 0
        }
        _result
      } finally {
        _stmt.close()
      }
    }
  }

  public override suspend fun deleteById(id: String) {
    val _sql: String = "DELETE FROM transfer_history WHERE id = ?"
    return performSuspending(__db, false, true) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        var _argIndex: Int = 1
        _stmt.bindText(_argIndex, id)
        _stmt.step()
      } finally {
        _stmt.close()
      }
    }
  }

  public override suspend fun clearAll() {
    val _sql: String = "DELETE FROM transfer_history"
    return performSuspending(__db, false, true) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        _stmt.step()
      } finally {
        _stmt.close()
      }
    }
  }

  public override suspend fun deleteOlderThan(cutoffMs: Long): Int {
    val _sql: String = "DELETE FROM transfer_history WHERE timestampMs < ?"
    return performSuspending(__db, false, true) { _connection ->
      val _stmt: SQLiteStatement = _connection.prepare(_sql)
      try {
        var _argIndex: Int = 1
        _stmt.bindLong(_argIndex, cutoffMs)
        _stmt.step()
        getTotalChangedRows(_connection)
      } finally {
        _stmt.close()
      }
    }
  }

  public companion object {
    public fun getRequiredConverters(): List<KClass<*>> = emptyList()
  }
}
