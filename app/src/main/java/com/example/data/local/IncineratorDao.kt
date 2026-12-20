package com.example.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.model.IncineratorRecord
import kotlinx.coroutines.flow.Flow

@Dao
interface IncineratorDao {

    @Query("SELECT * FROM incinerator_records WHERE dateString = :date ORDER BY timestamp DESC")
    fun getRecordsForDate(date: String): Flow<List<IncineratorRecord>>

    @Query("SELECT * FROM incinerator_records ORDER BY timestamp DESC")
    fun getAllRecords(): Flow<List<IncineratorRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecord(record: IncineratorRecord): Long

    @Update
    suspend fun updateRecord(record: IncineratorRecord)

    @Delete
    suspend fun deleteRecord(record: IncineratorRecord)

    @Query("DELETE FROM incinerator_records WHERE id = :id")
    suspend fun deleteRecordById(id: Long)

    @Query("DELETE FROM incinerator_records")
    suspend fun deleteAllRecords()
}
