package com.tracepad.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * The device database. Each version's schema is exported to `android/app/schemas/`,
 * so later versions can add Room migrations.
 */
@Database(
    entities = [
        NoteEntity::class,
        NoteVersionEntity::class,
        ChecklistTickEntity::class,
        DraftEntity::class,
        ConflictEntity::class,
        HistoryEventEntity::class,
        LabelEntity::class,
        NoteLabelEntity::class,
        ReminderEntity::class,
        OutboxEntity::class,
        LocalSyncStateEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class TracepadDatabase : RoomDatabase() {
    abstract fun noteDao(): NoteDao
    abstract fun conflictDao(): ConflictDao
    abstract fun historyDao(): HistoryDao
    abstract fun labelDao(): LabelDao
    abstract fun reminderDao(): ReminderDao
    abstract fun outboxDao(): OutboxDao
    abstract fun localSyncStateDao(): LocalSyncStateDao

    companion object {
        const val FILE_NAME = "tracepad.db"

        /** The app's database file. Open it once per process. */
        fun open(context: Context): TracepadDatabase =
            Room.databaseBuilder(context.applicationContext, TracepadDatabase::class.java, FILE_NAME).build()
    }
}
