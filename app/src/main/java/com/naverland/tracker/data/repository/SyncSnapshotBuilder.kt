package com.naverland.tracker.data.repository

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.data.remote.dto.RemoteArticleItem
import com.naverland.tracker.util.ArticleIdentityMatcher
import com.naverland.tracker.util.ListingUnitGrouper
import com.naverland.tracker.util.TradeStats
import com.naverland.tracker.util.UnitChangeResolver

/**
 * 오늘 수집한 광고 목록과 직전 기록을 비교해 오늘자 스냅샷(광고별 기록 + 일별 통계)을 만듭니다.
 * DB·네트워크에 의존하지 않는 순수 계산이라 단위 테스트가 가능합니다.
 *
 * 건수·최저/최고가·신규/종료는 모두 "세대" 기준입니다.
 * (같은 세대를 중개사 여러 곳이 올린 광고는 1건으로 셉니다.)
 */
object SyncSnapshotBuilder {

    data class Result(
        val articleEntities: List<ArticleSnapshotEntity>,
        val dailySnapshots: List<DailySnapshotEntity>,
        /** 단지 전체("ALL") 집계. dailySnapshots 에도 포함되어 있습니다. */
        val total: DailySnapshotEntity
    )

    /**
     * @param hasEarlierSnapshot 오늘보다 앞선 날짜에 수집에 성공한 기록이 있는지.
     *   없으면 최초 수집이므로 오늘 광고를 "신규"로 세지 않습니다.
     */
    fun build(
        complexNo: String,
        todayStr: String,
        pyeongList: List<ComplexPyeongInfo>,
        remoteArticles: List<RemoteArticleItem>,
        previousActiveArticles: List<ArticleSnapshotEntity>,
        recentRemovedPool: List<ArticleSnapshotEntity>,
        hasEarlierSnapshot: Boolean,
        syncedAt: Long
    ): Result {
        // 1) 광고 단위 매칭: 유지 / 호가변동 / 재등록 / 신규 / 사라짐
        val matchOutput = ArticleIdentityMatcher.matchArticles(
            complexNo = complexNo,
            todayStr = todayStr,
            currentItems = remoteArticles,
            previousActiveArticles = previousActiveArticles,
            isFirstSnapshot = !hasEarlierSnapshot,
            recentRemovedPool = recentRemovedPool
        )

        // 2) 세대 단위 묶음
        val unitIdByArticleNo = ListingUnitGrouper.assignUnitIds(
            complexNo = complexNo,
            ads = matchOutput.activeResults.map { ListingUnitGrouper.Ad(it.item, it.previousUnitId) }
        )
        val previousUnitIds = previousActiveArticles.map { it.effectiveUnitId }.toHashSet()

        // 어제의 광고가 같은 번호로 오늘도 이어지고 있는 세대
        val continuingUnitIds = matchOutput.activeResults
            .filter { it.changeStatus in UnitChangeResolver.CONTINUING_STATUSES }
            .map { unitIdByArticleNo.getValue(it.item.articleNo) }
            .toHashSet()

        // 동일 동·평형·비노출 층대(저/중/고)에 "서로 다른 세대(unitId)"가 2개 이상일 때만 구분 라벨 부여
        // (같은 세대의 중복 광고 여러 개가 서로 다른 매물처럼 라벨링되는 현상 방지)
        val unitFloorClusterLabels = buildUnitFloorClusterLabels(
            activeResults = matchOutput.activeResults,
            unitIdByArticleNo = unitIdByArticleNo
        )

        val activeAds = matchOutput.activeResults.map { matched ->
            val item = matched.item
            val unitId = unitIdByArticleNo.getValue(item.articleNo)
            val status = when {
                // 광고는 새로 올라왔지만 세대는 어제도 매물로 나와 있었다면 "신규"가 아니라 "광고 추가"
                matched.changeStatus == ArticleSnapshotEntity.CHANGE_NEW && unitId in previousUnitIds ->
                    ArticleSnapshotEntity.CHANGE_AD_ADDED
                // 같은 세대의 다른 광고가 계속 이어지고 있다면, 호가 변동 없는 "재등록"은
                // 세대가 내렸다 다시 나온 것이 아니라 중개사 광고가 교체된 것
                matched.changeStatus == ArticleSnapshotEntity.CHANGE_RELISTED && unitId in continuingUnitIds ->
                    ArticleSnapshotEntity.CHANGE_AD_ADDED
                else -> matched.changeStatus
            }
            ArticleSnapshotEntity(
                complexNo = complexNo,
                date = todayStr,
                articleNo = item.articleNo,
                propertyUid = matched.propertyUid,
                unitId = unitId,
                previousArticleNo = matched.previousArticleNo,
                relistCount = matched.relistCount,
                isExactFloor = matched.isExactFloor,
                floorClusterLabel = unitFloorClusterLabels[unitId].orEmpty(),
                articleName = item.articleName,
                tradeTypeCode = item.tradeTypeCode,
                tradeTypeName = item.tradeTypeName,
                areaNo = item.areaNo,
                areaName = item.areaName,
                supplyArea = item.supplyArea,
                exclusiveArea = item.exclusiveArea,
                buildingName = item.buildingName,
                floorInfo = item.floorInfo,
                direction = item.direction,
                dealOrWarrantPrc = item.dealOrWarrantPrc,
                priceManwon = item.priceManwon,
                rentPrc = item.rentPrc,
                rentPriceManwon = item.rentPriceManwon,
                articleConfirmYmd = item.articleConfirmYmd,
                articleFeatureDesc = item.articleFeatureDesc,
                tagListText = item.tagList.joinToString(","),
                realtorName = item.realtorName,
                sameAddrCnt = item.sameAddrCnt,
                sameAddrMaxPrc = item.sameAddrMaxPrc,
                sameAddrMinPrc = item.sameAddrMinPrc,
                changeStatus = status,
                previousPriceManwon = matched.previousPriceManwon,
                priceDiffManwon = matched.priceDiffManwon,
                syncedAt = syncedAt
            )
        }

        // 3) 세대 기준 변동: 세대의 최저 호가를 직전 기록과 비교해 같은 세대의 모든 광고에 기록합니다.
        val unitChanges = UnitChangeResolver.resolve(activeAds, previousActiveArticles)
        val activeEntities = activeAds.map { ad ->
            val change = unitChanges.getValue(ad.unitId)
            ad.copy(unitChangeStatus = change.status, unitPriceDiffManwon = change.priceDiffManwon)
        }

        // 4) 사라진 광고: 같은 세대의 다른 광고가 남아 있으면 "광고 내림", 세대의 광고가 모두 사라졌으면 "종료"
        val goneEntities = matchOutput.stillRemovedEntities.map { gone ->
            val unitId = gone.effectiveUnitId
            // 세대가 오늘도 노출 중이면 그 세대의 오늘 상태를, 아니면 "종료"를 세대 상태로 남깁니다.
            val continuingUnitChange = unitChanges[unitId]
            gone.copy(
                id = 0L,
                date = todayStr,
                unitId = unitId,
                changeStatus = if (continuingUnitChange != null) {
                    ArticleSnapshotEntity.CHANGE_AD_WITHDRAWN
                } else {
                    ArticleSnapshotEntity.CHANGE_REMOVED
                },
                previousPriceManwon = gone.priceManwon,
                priceDiffManwon = 0L,
                unitChangeStatus = continuingUnitChange?.status ?: ArticleSnapshotEntity.CHANGE_REMOVED,
                unitPriceDiffManwon = continuingUnitChange?.priceDiffManwon ?: 0L,
                syncedAt = syncedAt
            )
        }

        // 5) 세대 기준 일별 통계 (전체 + 평형별)
        val activeUnits = ListingUnitGrouper.summarize(activeEntities)
        val removedUnits = ListingUnitGrouper.summarize(
            goneEntities.filter { it.changeStatus == ArticleSnapshotEntity.CHANGE_REMOVED }
        )

        val total = buildDaily(
            complexNo = complexNo,
            date = todayStr,
            areaNo = "ALL",
            areaName = "전체",
            units = activeUnits,
            adCount = activeEntities.size,
            removedUnitCount = removedUnits.size,
            syncedAt = syncedAt
        )
        val perPyeong = pyeongList.map { pyeong ->
            buildDaily(
                complexNo = complexNo,
                date = todayStr,
                areaNo = pyeong.areaNo,
                areaName = pyeong.areaName,
                units = activeUnits.filter { it.areaNo == pyeong.areaNo },
                adCount = activeEntities.count { it.areaNo == pyeong.areaNo },
                removedUnitCount = removedUnits.count { it.areaNo == pyeong.areaNo },
                syncedAt = syncedAt
            )
        }

        return Result(
            articleEntities = activeEntities + goneEntities,
            dailySnapshots = listOf(total) + perPyeong,
            total = total
        )
    }

    private fun buildUnitFloorClusterLabels(
        activeResults: List<ArticleIdentityMatcher.MatchedArticleResult>,
        unitIdByArticleNo: Map<String, String>
    ): Map<String, String> {
        val byUnit = activeResults.groupBy { unitIdByArticleNo.getValue(it.item.articleNo) }
        val labels = HashMap<String, String>()

        // 세대 내 광고 중 하나라도 구체 층수(예: 27/29)가 있으면 층이 확인된 세대이므로 비노출 클러스터 대상에서 제외
        val vagueUnits = byUnit.filter { (_, members) -> members.none { it.isExactFloor } }

        vagueUnits.entries
            .groupBy { (_, members) ->
                val sample = members.first().item
                val spec = ArticleIdentityMatcher.parseFloorSpec(sample.floorInfo)
                val dong = sample.buildingName.trim().removeSuffix("동").trim()
                "${dong}_${sample.areaName}_${sample.tradeTypeCode}_${spec.floorBand}"
            }
            .values
            .forEach { unitGroup ->
                if (unitGroup.size > 1) {
                    unitGroup.forEachIndexed { seqIdx, (unitId, members) ->
                        val spec = ArticleIdentityMatcher.parseFloorSpec(members.first().item.floorInfo)
                        val bandKor = when (spec.floorBand) {
                            ArticleIdentityMatcher.FloorBand.LOW -> "저층"
                            ArticleIdentityMatcher.FloorBand.MID -> "중층"
                            ArticleIdentityMatcher.FloorBand.HIGH -> "고층"
                            else -> "비노출층"
                        }
                        labels[unitId] = "동일동 $bandKor 개별매물 #${seqIdx + 1} (타세대 구분됨)"
                    }
                }
            }

        return labels
    }

    private fun buildDaily(
        complexNo: String,
        date: String,
        areaNo: String,
        areaName: String,
        units: List<ListingUnitGrouper.UnitSummary>,
        adCount: Int,
        removedUnitCount: Int,
        syncedAt: Long
    ): DailySnapshotEntity {
        // 거래유형별 건수·호가 범위는 화면 요약과 같은 계산을 씁니다.
        val stats = TradeStats.ofSummaries(units)

        return DailySnapshotEntity(
            complexNo = complexNo,
            date = date,
            areaNo = areaNo,
            areaName = areaName,
            dealCount = stats.dealCount,
            leaseCount = stats.leaseCount,
            rentCount = stats.rentCount,
            totalAdCount = adCount,
            dealMinPriceManwon = stats.dealMinPriceManwon,
            dealMaxPriceManwon = stats.dealMaxPriceManwon,
            dealAvgPriceManwon = stats.dealAvgPriceManwon,
            leaseMinPriceManwon = stats.leaseMinPriceManwon,
            leaseMaxPriceManwon = stats.leaseMaxPriceManwon,
            leaseAvgPriceManwon = stats.leaseAvgPriceManwon,
            rentMinDepositManwon = stats.rentMinDepositManwon,
            rentMinMonthlyManwon = stats.rentMinMonthlyManwon,
            newArticleCount = units.count { it.isNew },
            relistedArticleCount = units.count { it.isRelisted },
            removedArticleCount = removedUnitCount,
            priceChangedCount = units.count { it.isPriceChanged },
            syncedAt = syncedAt
        )
    }
}
