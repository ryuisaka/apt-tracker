package com.naverland.tracker.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.naverland.tracker.data.local.dao.ComplexDao
import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComparisonComplexCacheEntity
import com.naverland.tracker.data.local.entity.ComparisonStateEntity
import com.naverland.tracker.data.local.entity.ComplexEntity
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.data.local.entity.OfficialPriceEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.data.local.entity.RealTxInferenceEntity
import com.naverland.tracker.data.local.entity.SyncLogEntity

@Database(
    entities = [
        ComplexEntity::class,
        DailySnapshotEntity::class,
        ArticleSnapshotEntity::class,
        RealTransactionEntity::class,
        RealTxInferenceEntity::class,
        OfficialPriceEntity::class,
        SyncLogEntity::class,
        ComparisonStateEntity::class,
        ComparisonComplexCacheEntity::class
    ],
    version = AppDatabase.SCHEMA_VERSION,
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

        /**
         * v7: 백업·복원 시 단지 비교 슬롯·필터 설정과 미등록 비교 단지 캐시도 그대로 복구되도록
         * comparison_state 및 comparison_complex_cache 테이블 추가.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `comparison_state` (" +
                        "`id` INTEGER NOT NULL, " +
                        "`slotsJson` TEXT NOT NULL, " +
                        "`tradeTypeCode` TEXT NOT NULL, " +
                        "`periodPresetName` TEXT NOT NULL, " +
                        "`customStartDate` TEXT NOT NULL, " +
                        "`customEndDate` TEXT NOT NULL, " +
                        "`quickPresetAsBundle` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`)" +
                        ")"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `comparison_complex_cache` (" +
                        "`complexNo` TEXT NOT NULL, " +
                        "`overviewJson` TEXT NOT NULL, " +
                        "`snapshotsJson` TEXT NOT NULL, " +
                        "`transactionsJson` TEXT NOT NULL, " +
                        "`cachedDate` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`complexNo`)" +
                        ")"
                )
            }
        }

        /**
         * v8: 국토부 실거래 등기·동·해제·거래주체 연동 및 미등기 시점 추론 박제(사후 적중 검증) 지원.
         * - complexes: 법정동코드(cortarNo), 지번(detailAddress), 도로명주소(roadAddress) 추가
         * - real_transactions: 등기일자(registrationDate), 해제여부(isCancelled), 해제일(cancelDate), 매수/매도 주체 추가
         * - real_tx_inferences: 등기 전 매물 추론 결과 영구 박제 테이블 추가
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE complexes ADD COLUMN cortarNo TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE complexes ADD COLUMN detailAddress TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE complexes ADD COLUMN roadAddress TEXT NOT NULL DEFAULT ''")

                db.execSQL("ALTER TABLE real_transactions ADD COLUMN registrationDate TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE real_transactions ADD COLUMN isCancelled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE real_transactions ADD COLUMN cancelDate TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE real_transactions ADD COLUMN buyerType TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE real_transactions ADD COLUMN sellerType TEXT NOT NULL DEFAULT ''")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `real_tx_inferences` (" +
                        "`inferenceKey` TEXT NOT NULL, " +
                        "`complexNo` TEXT NOT NULL, " +
                        "`tradeTypeCode` TEXT NOT NULL, " +
                        "`areaNo` TEXT NOT NULL, " +
                        "`formattedDate` TEXT NOT NULL, " +
                        "`floor` TEXT NOT NULL, " +
                        "`dealPriceManwon` INTEGER NOT NULL, " +
                        "`monthlyRentManwon` INTEGER NOT NULL, " +
                        "`primaryUnitId` TEXT NOT NULL, " +
                        "`primaryDong` TEXT NOT NULL, " +
                        "`primaryFloorInfo` TEXT NOT NULL, " +
                        "`primaryDirection` TEXT NOT NULL, " +
                        "`primaryAskPriceManwon` INTEGER NOT NULL, " +
                        "`primaryAskRentManwon` INTEGER NOT NULL, " +
                        "`priceDiffFromAskManwon` INTEGER NOT NULL, " +
                        "`isRentDiff` INTEGER NOT NULL, " +
                        "`statusDate` TEXT NOT NULL, " +
                        "`confidence` TEXT NOT NULL, " +
                        "`score` INTEGER NOT NULL, " +
                        "`alternativesJson` TEXT NOT NULL, " +
                        "`pinnedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`inferenceKey`)" +
                        ")"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_real_tx_inferences_complexNo` " +
                        "ON `real_tx_inferences` (`complexNo`)"
                )
                db.execSQL("UPDATE complexes SET lastReferenceSyncedAt = 0")
            }
        }

        const val DATABASE_NAME = "naver_land_tracker.db"

        /** 현재 스키마 버전. 올릴 때는 Migration 을 함께 추가합니다. */
        const val SCHEMA_VERSION = 8

        /** 이보다 오래된 버전의 파일은 이력을 버리고 새로 만들기 때문에 백업으로도 받지 않습니다. */
        const val OLDEST_MIGRATABLE_VERSION = 4

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: build(context, DATABASE_NAME).also { INSTANCE = it }
            }
        }

        /**
         * [name] 파일을 앱 DB 와 같은 스키마·마이그레이션으로 엽니다.
         * 백업에서 꺼낸 파일을 읽을 때도 이것을 써서, 예전 버전의 백업이 같은 경로로 올라오게 합니다.
         * [callback] 으로는 파일이 새로 만들어지거나 비워졌는지 알 수 있습니다.
         */
        fun build(context: Context, name: String, callback: Callback? = null): AppDatabase {
            return Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, name)
                .apply { if (callback != null) addCallback(callback) }
                // v1~v3 는 샘플(가짜) 데이터가 섞여 저장되던 시험판 스키마라 이력을 버리고 새로 시작합니다.
                // v4 부터는 누적 이력을 보존해야 하므로, 스키마를 바꿀 때는 반드시
                // Migration 을 작성해 addMigrations(...) 로 등록하세요. (없으면 실행 시 예외 발생)
                .fallbackToDestructiveMigrationFrom(1, 2, 3)
                .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                .build()
        }
    }
}
