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
    version = 6,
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

        /**
         * v6: 세대 기준 변동 상태·변동액 컬럼 추가, 세대별 이력 조회용 인덱스 추가.
         * 기존 기록의 새 컬럼은 빈 값으로 두며, 조회할 때 광고 상태들로부터 추정합니다.
         * SQL 조회에 쓰이지 않던 propertyUid 인덱스는 제거합니다.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE article_snapshots ADD COLUMN unitChangeStatus TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE article_snapshots ADD COLUMN unitPriceDiffManwon INTEGER NOT NULL DEFAULT 0")
                db.execSQL("DROP INDEX IF EXISTS index_article_snapshots_complexNo_propertyUid")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_article_snapshots_complexNo_unitId " +
                        "ON article_snapshots (complexNo, unitId)"
                )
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
                    .addMigrations(MIGRATION_4_5, MIGRATION_5_6)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
