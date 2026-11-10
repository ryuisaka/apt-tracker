package com.naverland.tracker.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.naverland.tracker.data.local.dao.ComplexDao
import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComplexEntity
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.data.local.entity.OfficialPriceEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.data.local.entity.SyncLogEntity

@Database(
    entities = [
        ComplexEntity::class,
        DailySnapshotEntity::class,
        ArticleSnapshotEntity::class,
        RealTransactionEntity::class,
        OfficialPriceEntity::class,
        SyncLogEntity::class
    ],
    version = 5,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun complexDao(): ComplexDao

    companion object {
        /**
         * v5: 실거래가·공시가격 수집 결과 설명 컬럼 추가.
         * v4 의 실거래가 수집은 잘못된 주소를 호출해 항상 0건이었으므로,
         * 다음 동기화에서 바로 다시 받도록 마지막 수집 시각을 초기화합니다.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE complexes ADD COLUMN referenceSyncReport TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE complexes SET lastReferenceSyncedAt = 0")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "naver_land_tracker.db"
                )
                    // v1~v3 는 샘플(가짜) 데이터가 섞여 저장되던 시험판 스키마라 이력을 버리고 새로 시작합니다.
                    // v4 부터는 누적 이력을 보존해야 하므로, 스키마를 바꿀 때는 반드시
                    // Migration 을 작성해 addMigrations(...) 로 등록하세요. (없으면 실행 시 예외 발생)
                    .fallbackToDestructiveMigrationFrom(1, 2, 3)
                    .addMigrations(MIGRATION_4_5)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
