package com.daylist.bay.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks WHERE deletedEpochMillis IS NULL")
    fun observeAll(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE deletedEpochMillis IS NULL")
    suspend fun getAllActive(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE deletedEpochMillis IS NOT NULL ORDER BY deletedEpochMillis DESC")
    fun observeDeleted(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE deletedEpochMillis IS NOT NULL ORDER BY deletedEpochMillis DESC")
    suspend fun getDeleted(): List<TaskEntity>

    @Query("SELECT * FROM tasks")
    suspend fun getAllIncludingDeleted(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE dirty = 1 ORDER BY updatedAtMillis ASC")
    suspend fun getDirty(): List<TaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: TaskEntity)

    @Query("UPDATE tasks SET version = :serverVersion, baseVersion = :serverVersion, dirty = 0 WHERE uid = :uid AND version <= :serverVersion")
    suspend fun markSynced(uid: String, serverVersion: Long)

    @Query("UPDATE tasks SET baseVersion = :serverVersion WHERE uid = :uid AND version > :serverVersion AND baseVersion < :serverVersion")
    suspend fun advanceBaseVersion(uid: String, serverVersion: Long)

    @Query("UPDATE tasks SET dirty = 1, baseVersion = 0")
    suspend fun markAllDirty()
}
