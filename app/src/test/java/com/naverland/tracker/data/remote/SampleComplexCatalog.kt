package com.naverland.tracker.data.remote

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.data.remote.dto.ComplexRemoteBundle
import com.naverland.tracker.data.remote.dto.RemoteArticleItem
import com.naverland.tracker.data.remote.dto.RemoteComplexOverview
import com.naverland.tracker.data.remote.dto.RemoteOfficialPriceItem
import com.naverland.tracker.data.remote.dto.RemoteRealTransactionItem
import com.naverland.tracker.data.remote.dto.SearchComplexItem
import com.naverland.tracker.util.PriceParser
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * 테스트 전용 가상 데이터. 매물 식별 엔진을 검증하기 위해 지어낸 값이며 실제 시세가 아닙니다.
 * 앱 본체(main)에서는 참조하지 않습니다.
 */
object SampleComplexCatalog {

    val builtInSearchCatalog: List<SearchComplexItem> = listOf(
        SearchComplexItem(
            complexNo = "162257",
            complexName = "e편한세상구성역플랫폼시티",
            cortarAddress = "경기도 용인시 기흥구 마북동",
            realEstateTypeName = "아파트",
            totalHouseholdCount = 999,
            totalDongCount = 12,
            useApproveYmd = "202705",
            dealCount = 46,
            leaseCount = 28,
            rentCount = 14
        ),
        SearchComplexItem(
            complexNo = "111515",
            complexName = "헬리오시티",
            cortarAddress = "서울특별시 송파구 가락동",
            realEstateTypeName = "아파트",
            totalHouseholdCount = 9510,
            totalDongCount = 84,
            useApproveYmd = "201812",
            dealCount = 185,
            leaseCount = 142,
            rentCount = 68
        ),
        SearchComplexItem(
            complexNo = "108854",
            complexName = "마포래미안푸르지오",
            cortarAddress = "서울특별시 마포구 아현동",
            realEstateTypeName = "아파트",
            totalHouseholdCount = 3885,
            totalDongCount = 51,
            useApproveYmd = "201409",
            dealCount = 74,
            leaseCount = 48,
            rentCount = 21
        ),
        SearchComplexItem(
            complexNo = "146479",
            complexName = "올림픽파크포레온",
            cortarAddress = "서울특별시 강동구 둔촌동",
            realEstateTypeName = "아파트",
            totalHouseholdCount = 12032,
            totalDongCount = 85,
            useApproveYmd = "202411",
            dealCount = 210,
            leaseCount = 195,
            rentCount = 92
        ),
        SearchComplexItem(
            complexNo = "23511",
            complexName = "판교푸르지오그랑블",
            cortarAddress = "경기도 성남시 분당구 백현동",
            realEstateTypeName = "아파트",
            totalHouseholdCount = 948,
            totalDongCount = 14,
            useApproveYmd = "201107",
            dealCount = 31,
            leaseCount = 19,
            rentCount = 8
        )
    )

    fun buildFallbackBundle(complexNo: String, customName: String? = null): ComplexRemoteBundle {
        return when (complexNo) {
            "162257" -> buildGuseongPlatformCityBundle()
            else -> buildGenericComplexBundle(complexNo, customName)
        }
    }

    private fun buildGuseongPlatformCityBundle(): ComplexRemoteBundle {
        val pyeongs = listOf(
            ComplexPyeongInfo("1", "59A㎡", 81.42, 59.96, "24평A"),
            ComplexPyeongInfo("2", "59B㎡", 82.10, 59.98, "24평B"),
            ComplexPyeongInfo("3", "74㎡", 99.85, 74.95, "30평"),
            ComplexPyeongInfo("4", "84A㎡", 112.60, 84.97, "34평A"),
            ComplexPyeongInfo("5", "84B㎡", 113.15, 84.99, "34평B"),
            ComplexPyeongInfo("6", "114㎡", 149.80, 114.92, "45평")
        )

        val overview = RemoteComplexOverview(
            complexNo = "162257",
            complexName = "e편한세상구성역플랫폼시티",
            cortarAddress = "경기도 용인시 기흥구 마북동 (구성역 GTX-A·수인분당선)",
            realEstateTypeName = "아파트·분양권",
            totalHouseholdCount = 999,
            totalDongCount = 12,
            useApproveYmd = "2027.05 예정",
            minSupplyArea = 81.42,
            maxSupplyArea = 149.80,
            pyeongList = pyeongs
        )

        val todayStr = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        val articles = listOf(
            // 59A 매매/전세/월세
            createArticle("261100101", "e편한세상구성역플랫폼시티", "A1", "매매", "1", "59A㎡", 81.42, 59.96, "101동", "16/29", "남동향", 91500L, 0L, todayStr, "GTX구성역 도보권 로얄동 중층 급매물, 시스템에어컨 풀옵션", listOf("역세권", "신축대단지", "로얄층"), "구성플랫폼공인중개사사무소", 2),
            createArticle("261100102", "e편한세상구성역플랫폼시티", "A1", "매매", "1", "59A㎡", 81.42, 59.96, "103동", "22/32", "남향", 94000L, 0L, todayStr, "막힘없는 판상형 4Bay 남향 고층, 조망권 우수", listOf("4베이", "고층", "남향"), "GTX구성역으뜸공인중개사", 1),
            createArticle("261100103", "e편한세상구성역플랫폼시티", "A1", "매매", "2", "59B㎡", 82.10, 59.98, "104동", "저/28", "남서향", 89500L, 0L, todayStr, "실입주 및 투자 추천, 최저가 호가 조정 매물, 올확장 풀옵션", listOf("급매", "즉시상담"), "마북센트럴공인중개사", 1),
            createArticle("261100104", "e편한세상구성역플랫폼시티", "B1", "전세", "1", "59A㎡", 81.42, 59.96, "102동", "14/29", "남향", 52000L, 0L, todayStr, "신축 첫입주 컨디션, 융자무 안전전세", listOf("융자금없는", "첫입주"), "구성플랫폼공인중개사사무소", 1),
            createArticle("261100105", "e편한세상구성역플랫폼시티", "B1", "전세", "2", "59B㎡", 82.10, 59.98, "104동", "18/28", "남동향", 50000L, 0L, todayStr, "채광 훌륭한 로얄층, 전세대출 동의 가능", listOf("로얄층", "전세대출가능"), "보정스마트공인중개사", 1),
            createArticle("261100106", "e편한세상구성역플랫폼시티", "B2", "월세", "1", "59A㎡", 81.42, 59.96, "101동", "7/29", "남향", 10000L, 175L, todayStr, "보증금 조절 가능, 커뮤니티 인접 동", listOf("보증금조정가능", "역세권"), "구성플랫폼공인중개사사무소", 1),

            // 74㎡ 매매/전세/월세 (비노출 중층 재등록 매물 포함)
            createArticle("261100201", "e편한세상구성역플랫폼시티", "A1", "매매", "3", "74㎡", 99.85, 74.95, "105동", "중/32", "남향", 108500L, 0L, todayStr, "선호도 높은 74타입 판상형 로얄동 중층, 중문 시스템에어컨 팬트리 완비", listOf("판상형", "로얄동", "대단지"), "GTX구성역으뜸공인중개사", 2),
            createArticle("261100202", "e편한세상구성역플랫폼시티", "A1", "매매", "3", "74㎡", 99.85, 74.95, "106동", "11/30", "남동향", 105000L, 0L, todayStr, "초등학교 인접 동, 풀옵션 무상선택 포함", listOf("학세권", "풀옵션"), "마북센트럴공인중개사", 1),
            createArticle("261100203", "e편한세상구성역플랫폼시티", "B1", "전세", "3", "74㎡", 99.85, 74.95, "105동", "15/32", "남향", 61000L, 0L, todayStr, "드레스룸 및 팬트리 특화 구조, 깔끔한 남향", listOf("팬트리", "남향"), "구성플랫폼공인중개사사무소", 1),
            createArticle("261100204", "e편한세상구성역플랫폼시티", "B2", "월세", "3", "74㎡", 99.85, 74.95, "106동", "12/30", "남동향", 20000L, 165L, todayStr, "반전세 형태, 보증금 증액/감액 협의 가능", listOf("반전세", "조망권"), "보정스마트공인중개사", 1),

            // 84A / 84B 매매/전세/월세
            // (1) 261100301: 어제 #261088777 이었다가 삭제 후 매물번호 바꾸고 1,500만 인하하여 재등록한 매물
            createArticle("261100301", "e편한세상구성역플랫폼시티", "A1", "매매", "4", "84A㎡", 112.60, 84.97, "107동", "24/35", "남향", 123500L, 0L, todayStr, "단지 중앙공원 조망 로얄동 고층, 4Bay 맞통풍 판상형", listOf("조망권", "4베이", "로얄동"), "구성플랫폼공인중개사사무소", 3),
            // (2) 261100302 & 261100310: 동일 108동 84A㎡ '중/35' 남향이지만 서로 다른 세대(공실 올확장 vs 세입자안고 기본상태)인 2개의 별도 매물!
            createArticle("261100302", "e편한세상구성역플랫폼시티", "A1", "매매", "4", "84A㎡", 112.60, 84.97, "108동", "중/35", "남향", 121000L, 0L, todayStr, "공실 즉시입주 가능, 올확장 시스템에어컨5대 풀옵션 정남향 중층", listOf("즉시입주", "풀옵션", "역세권"), "GTX구성역으뜸공인중개사", 1),
            createArticle("261100310", "e편한세상구성역플랫폼시티", "A1", "매매", "4", "84A㎡", 112.60, 84.97, "108동", "중/35", "남향", 118500L, 0L, todayStr, "세입자 거주중 전세안고 갭투자 추천, 기본상태 깨끗한 중층 급매", listOf("급매", "갭투자", "역세권"), "보정스마트공인중개사", 1),
            createArticle("261100303", "e편한세상구성역플랫폼시티", "A1", "매매", "4", "84A㎡", 112.60, 84.97, "109동", "28/35", "남동향", 127000L, 0L, todayStr, "최상급 조망 로얄층, 고급 마감재 옵션 전체 적용", listOf("고층", "풀옵션"), "플랫폼시티대표공인중개사", 2),
            createArticle("261100304", "e편한세상구성역플랫폼시티", "A1", "매매", "5", "84B㎡", 113.15, 84.99, "110동", "17/34", "남서향", 117500L, 0L, todayStr, "이면개방형 거실로 개방감 극대화, 주인 직접 의뢰 매물", listOf("개방감", "정남서향"), "마북센트럴공인중개사", 1),
            createArticle("261100305", "e편한세상구성역플랫폼시티", "B1", "전세", "4", "84A㎡", 112.60, 84.97, "107동", "16/35", "남향", 68000L, 0L, todayStr, "선호도 1위 84A 로얄층 귀한 전세, 융자 없음", listOf("융자금없는", "로얄층"), "구성플랫폼공인중개사사무소", 2),
            createArticle("261100306", "e편한세상구성역플랫폼시티", "B1", "전세", "4", "84A㎡", 112.60, 84.97, "108동", "저/35", "남향", 65500L, 0L, todayStr, "전세 최저가, 어린이집 및 커뮤니티 바로 옆 동", listOf("최저가", "커뮤니티"), "GTX구성역으뜸공인중개사", 1),
            createArticle("261100307", "e편한세상구성역플랫폼시티", "B1", "전세", "5", "84B㎡", 113.15, 84.99, "110동", "21/34", "남서향", 65000L, 0L, todayStr, "고층 탁트인 시야, 에어컨 전실 설치", listOf("고층", "시스템에어컨"), "보정스마트공인중개사", 1),
            createArticle("261100308", "e편한세상구성역플랫폼시티", "B2", "월세", "4", "84A㎡", 112.60, 84.97, "109동", "19/35", "남향", 20000L, 210L, todayStr, "로얄층 남향 월세, 보증금 1억~4억 유동적 조절 가능", listOf("보증금조정가능", "남향"), "플랫폼시티대표공인중개사", 1),
            createArticle("261100309", "e편한세상구성역플랫폼시티", "B2", "월세", "5", "84B㎡", 113.15, 84.99, "110동", "10/34", "남동향", 10000L, 240L, todayStr, "법인 임차 환영, 주차 여유로운 신축 대단지", listOf("주차여유", "신축"), "마북센트럴공인중개사", 1),

            // 114㎡ 대형 평형
            createArticle("261100401", "e편한세상구성역플랫폼시티", "A1", "매매", "6", "114㎡", 149.80, 114.92, "111동", "23/35", "남향", 158000L, 0L, todayStr, "희소가치 높은 45평 대형 타입, 파노라마 공원뷰", listOf("대형평수", "조망권", "로얄층"), "플랫폼시티대표공인중개사", 1),
            createArticle("261100402", "e편한세상구성역플랫폼시티", "A1", "매매", "6", "114㎡", 149.80, 114.92, "112동", "15/35", "남향", 153000L, 0L, todayStr, "알파룸2개 광폭 거실, 풀옵션 하이엔드 인테리어", listOf("알파룸", "풀옵션"), "구성플랫폼공인중개사사무소", 1),
            createArticle("261100403", "e편한세상구성역플랫폼시티", "B1", "전세", "6", "114㎡", 149.80, 114.92, "111동", "18/35", "남향", 85000L, 0L, todayStr, "대형평수 귀한 무융자 전세, 장기거주 가능", listOf("융자금없는", "대형평수"), "GTX구성역으뜸공인중개사", 1)
        )

        val realTransactions = listOf(
            // 84A㎡ (34평A)
            RemoteRealTransactionItem("A1", "매매", "4", "84A㎡", 84.97, "107동", 2026, 11, 4, 121800L, 0L, PriceParser.formatManwon(121800L), "21층", "중개거래"),
            RemoteRealTransactionItem("A1", "매매", "4", "84A㎡", 84.97, "108동", 2026, 10, 27, 120500L, 0L, PriceParser.formatManwon(120500L), "16층", "중개거래"),
            RemoteRealTransactionItem("A1", "매매", "4", "84A㎡", 84.97, "109동", 2026, 9, 23, 122500L, 0L, PriceParser.formatManwon(122500L), "25층", "중개거래"),
            RemoteRealTransactionItem("A1", "매매", "4", "84A㎡", 84.97, "108동", 2026, 8, 14, 119500L, 0L, PriceParser.formatManwon(119500L), "10층", "중개거래"),
            RemoteRealTransactionItem("B1", "전세", "4", "84A㎡", 84.97, "107동", 2026, 11, 2, 67000L, 0L, PriceParser.formatManwon(67000L), "17층", "중개거래"),
            RemoteRealTransactionItem("B1", "전세", "4", "84A㎡", 84.97, "108동", 2026, 10, 15, 66000L, 0L, PriceParser.formatManwon(66000L), "11층", "중개거래"),
            RemoteRealTransactionItem("B2", "월세", "4", "84A㎡", 84.97, "109동", 2026, 10, 29, 20000L, 205L, "2억 / 205만", "15층", "중개거래"),

            // 84B㎡ (34평B)
            RemoteRealTransactionItem("A1", "매매", "5", "84B㎡", 84.99, "110동", 2026, 9, 28, 118000L, 0L, PriceParser.formatManwon(118000L), "19층", "중개거래"),
            RemoteRealTransactionItem("A1", "매매", "5", "84B㎡", 84.99, "110동", 2026, 8, 5, 116500L, 0L, PriceParser.formatManwon(116500L), "12층", "중개거래"),
            RemoteRealTransactionItem("B1", "전세", "5", "84B㎡", 84.99, "110동", 2026, 10, 18, 64500L, 0L, PriceParser.formatManwon(64500L), "14층", "중개거래"),
            RemoteRealTransactionItem("B2", "월세", "5", "84B㎡", 84.99, "110동", 2026, 9, 20, 10000L, 235L, "1억 / 235만", "8층", "중개거래"),

            // 59A㎡ (24평A)
            RemoteRealTransactionItem("A1", "매매", "1", "59A㎡", 59.96, "101동", 2026, 10, 19, 91200L, 0L, PriceParser.formatManwon(91200L), "18층", "중개거래"),
            RemoteRealTransactionItem("A1", "매매", "1", "59A㎡", 59.96, "103동", 2026, 9, 12, 90500L, 0L, PriceParser.formatManwon(90500L), "14층", "중개거래"),
            RemoteRealTransactionItem("B1", "전세", "1", "59A㎡", 59.96, "102동", 2026, 10, 22, 51000L, 0L, PriceParser.formatManwon(51000L), "12층", "중개거래"),
            RemoteRealTransactionItem("B2", "월세", "1", "59A㎡", 59.96, "101동", 2026, 10, 14, 10000L, 170L, "1억 / 170만", "9층", "중개거래"),

            // 59B㎡ (24평B)
            RemoteRealTransactionItem("A1", "매매", "2", "59B㎡", 59.98, "104동", 2026, 10, 5, 89000L, 0L, PriceParser.formatManwon(89000L), "11층", "중개거래"),
            RemoteRealTransactionItem("B1", "전세", "2", "59B㎡", 59.98, "104동", 2026, 9, 25, 49500L, 0L, PriceParser.formatManwon(49500L), "15층", "중개거래"),
            RemoteRealTransactionItem("B2", "월세", "2", "59B㎡", 59.98, "104동", 2026, 9, 10, 10000L, 165L, "1억 / 165만", "7층", "중개거래"),

            // 74㎡ (30평)
            RemoteRealTransactionItem("A1", "매매", "3", "74㎡", 74.95, "105동", 2026, 10, 11, 106500L, 0L, PriceParser.formatManwon(106500L), "14층", "중개거래"),
            RemoteRealTransactionItem("A1", "매매", "3", "74㎡", 74.95, "106동", 2026, 8, 29, 104500L, 0L, PriceParser.formatManwon(104500L), "9층", "중개거래"),
            RemoteRealTransactionItem("B1", "전세", "3", "74㎡", 74.95, "105동", 2026, 10, 8, 60000L, 0L, PriceParser.formatManwon(60000L), "20층", "중개거래"),
            RemoteRealTransactionItem("B2", "월세", "3", "74㎡", 74.95, "106동", 2026, 9, 18, 20000L, 160L, "2억 / 160만", "11층", "중개거래"),

            // 114㎡ (45평)
            RemoteRealTransactionItem("A1", "매매", "6", "114㎡", 114.92, "111동", 2026, 9, 15, 154500L, 0L, PriceParser.formatManwon(154500L), "25층", "중개거래"),
            RemoteRealTransactionItem("A1", "매매", "6", "114㎡", 114.92, "112동", 2026, 7, 20, 152000L, 0L, PriceParser.formatManwon(152000L), "18층", "중개거래"),
            RemoteRealTransactionItem("B1", "전세", "6", "114㎡", 114.92, "111동", 2026, 10, 2, 84000L, 0L, PriceParser.formatManwon(84000L), "16층", "중개거래"),
            RemoteRealTransactionItem("B2", "월세", "6", "114㎡", 114.92, "112동", 2026, 8, 11, 30000L, 260L, "3억 / 260만", "14층", "중개거래")
        )

        val officialPrices = listOf(
            // 2026년도 공시가격 (동별 세부 내역 포함)
            RemoteOfficialPriceItem(2026, "4", "84A㎡", 84.97, "107동", "로얄층 기준", 86800L, 82500L, 89500L, PriceParser.formatManwon(86800L), 4.8),
            RemoteOfficialPriceItem(2026, "4", "84A㎡", 84.97, "108동", "로얄층 기준", 85600L, 81500L, 88900L, PriceParser.formatManwon(85600L), 4.8),
            RemoteOfficialPriceItem(2026, "4", "84A㎡", 84.97, "109동", "로얄층 기준", 86200L, 82000L, 89200L, PriceParser.formatManwon(86200L), 4.8),
            RemoteOfficialPriceItem(2026, "5", "84B㎡", 84.99, "110동", "로얄층 기준", 83900L, 79800L, 86800L, PriceParser.formatManwon(83900L), 4.4),
            RemoteOfficialPriceItem(2026, "1", "59A㎡", 59.96, "101동", "기준층 평균", 62800L, 59500L, 65200L, PriceParser.formatManwon(62800L), 4.2),
            RemoteOfficialPriceItem(2026, "1", "59A㎡", 59.96, "102동", "기준층 평균", 62400L, 59200L, 64800L, PriceParser.formatManwon(62400L), 4.2),
            RemoteOfficialPriceItem(2026, "1", "59A㎡", 59.96, "103동", "기준층 평균", 62600L, 59400L, 65000L, PriceParser.formatManwon(62600L), 4.2),
            RemoteOfficialPriceItem(2026, "2", "59B㎡", 59.98, "104동", "기준층 평균", 61500L, 58500L, 63900L, PriceParser.formatManwon(61500L), 3.9),
            RemoteOfficialPriceItem(2026, "3", "74㎡", 74.95, "105동", "기준층 평균", 74800L, 71200L, 77500L, PriceParser.formatManwon(74800L), 4.5),
            RemoteOfficialPriceItem(2026, "3", "74㎡", 74.95, "106동", "기준층 평균", 74500L, 70900L, 77200L, PriceParser.formatManwon(74500L), 4.5),
            RemoteOfficialPriceItem(2026, "6", "114㎡", 114.92, "111동", "기준층 평균", 109800L, 104500L, 114200L, PriceParser.formatManwon(109800L), 5.1),
            RemoteOfficialPriceItem(2026, "6", "114㎡", 114.92, "112동", "기준층 평균", 109200L, 104000L, 113500L, PriceParser.formatManwon(109200L), 5.1),

            // 2025년도 공시가격
            RemoteOfficialPriceItem(2025, "4", "84A㎡", 84.97, "107~109동", "단지 평균", 81680L, 77800L, 84800L, PriceParser.formatManwon(81680L), 2.6),
            RemoteOfficialPriceItem(2025, "5", "84B㎡", 84.99, "110동", "단지 평균", 80360L, 76500L, 83100L, PriceParser.formatManwon(80360L), 2.5),
            RemoteOfficialPriceItem(2025, "1", "59A㎡", 59.96, "101~103동", "단지 평균", 59880L, 56900L, 62100L, PriceParser.formatManwon(59880L), 2.3),
            RemoteOfficialPriceItem(2025, "2", "59B㎡", 59.98, "104동", "단지 평균", 59190L, 56300L, 61500L, PriceParser.formatManwon(59190L), 2.2),
            RemoteOfficialPriceItem(2025, "3", "74㎡", 74.95, "105~106동", "단지 평균", 71570L, 68100L, 74100L, PriceParser.formatManwon(71570L), 2.5),
            RemoteOfficialPriceItem(2025, "6", "114㎡", 114.92, "111~112동", "단지 평균", 104470L, 99400L, 108600L, PriceParser.formatManwon(104470L), 2.9),

            // 2024년도 공시가격
            RemoteOfficialPriceItem(2024, "4", "84A㎡", 84.97, "107~109동", "단지 평균", 79610L, 75800L, 82600L, PriceParser.formatManwon(79610L), 1.8),
            RemoteOfficialPriceItem(2024, "1", "59A㎡", 59.96, "101~103동", "단지 평균", 58530L, 55600L, 60700L, PriceParser.formatManwon(58530L), 1.5)
        )

        return ComplexRemoteBundle(
            overview = overview,
            articles = articles,
            realTransactions = realTransactions,
            officialPrices = officialPrices
        )
    }

    private fun buildGenericComplexBundle(complexNo: String, customName: String?): ComplexRemoteBundle {
        val catalogItem = builtInSearchCatalog.find { it.complexNo == complexNo }
        val name = customName ?: catalogItem?.complexName ?: "단지번호 $complexNo 아파트"
        val address = catalogItem?.cortarAddress ?: "네이버 부동산 등록 단지"
        val households = catalogItem?.totalHouseholdCount ?: 1200
        val dongs = catalogItem?.totalDongCount ?: 14

        val pyeongs = listOf(
            ComplexPyeongInfo("1", "59㎡", 80.5, 59.9, "24평"),
            ComplexPyeongInfo("2", "84A㎡", 111.8, 84.9, "34평A"),
            ComplexPyeongInfo("3", "84B㎡", 112.4, 84.95, "34평B")
        )
        val todayStr = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        val articles = listOf(
            createArticle("${complexNo}01", name, "A1", "매매", "1", "59㎡", 80.5, 59.9, "101동", "12/25", "남향", 98000L, 0L, todayStr, "역세권 채광 좋은 중층 매물", listOf("역세권", "남향"), "단지대표공인중개사", 1),
            createArticle("${complexNo}02", name, "A1", "매매", "2", "84A㎡", 111.8, 84.9, "103동", "19/30", "남향", 132000L, 0L, todayStr, "판상형 4Bay 로얄동 로얄층", listOf("로얄동", "4베이"), "단지대표공인중개사", 2),
            createArticle("${complexNo}03", name, "B1", "전세", "2", "84A㎡", 111.8, 84.9, "104동", "15/30", "남동향", 72000L, 0L, todayStr, "융자 없는 깨끗한 전세", listOf("융자금없는"), "센트럴공인중개사", 1),
            createArticle("${complexNo}04", name, "B2", "월세", "1", "59㎡", 80.5, 59.9, "102동", "8/25", "남향", 10000L, 190L, todayStr, "보증금 조정 가능한 월세", listOf("보증금조정가능"), "센트럴공인중개사", 1)
        )
        val realTransactions = listOf(
            RemoteRealTransactionItem("A1", "매매", "2", "84A㎡", 84.9, "103동", 2026, 10, 25, 130000L, 0L, PriceParser.formatManwon(130000L), "17층", "중개거래"),
            RemoteRealTransactionItem("A1", "매매", "1", "59㎡", 59.9, "101동", 2026, 10, 10, 97000L, 0L, PriceParser.formatManwon(97000L), "10층", "중개거래"),
            RemoteRealTransactionItem("B1", "전세", "2", "84A㎡", 84.9, "104동", 2026, 10, 18, 71000L, 0L, PriceParser.formatManwon(71000L), "11층", "중개거래"),
            RemoteRealTransactionItem("B2", "월세", "1", "59㎡", 59.9, "102동", 2026, 9, 29, 10000L, 185L, "1억 / 185만", "8층", "중개거래")
        )
        val officialPrices = listOf(
            RemoteOfficialPriceItem(2026, "1", "59㎡", 59.9, "101동", "기준층 평균", 68000L, 64000L, 71000L, PriceParser.formatManwon(68000L), 3.8),
            RemoteOfficialPriceItem(2026, "2", "84A㎡", 84.9, "103동", "기준층 평균", 92000L, 88000L, 96000L, PriceParser.formatManwon(92000L), 4.1),
            RemoteOfficialPriceItem(2025, "2", "84A㎡", 84.9, "103동", "기준층 평균", 88300L, 84000L, 92000L, PriceParser.formatManwon(88300L), 2.8)
        )

        return ComplexRemoteBundle(
            overview = RemoteComplexOverview(
                complexNo = complexNo,
                complexName = name,
                cortarAddress = address,
                realEstateTypeName = "아파트",
                totalHouseholdCount = households,
                totalDongCount = dongs,
                useApproveYmd = catalogItem?.useApproveYmd ?: "2020.01",
                minSupplyArea = 80.5,
                maxSupplyArea = 112.4,
                pyeongList = pyeongs
            ),
            articles = articles,
            realTransactions = realTransactions,
            officialPrices = officialPrices
        )
    }

    /**
     * 초기 실행 시 최근 14일간의 일별 매물 추이(DailySnapshotEntity) 및 직전일 매물 스냅샷을 생성합니다.
     * 특히:
     * - 삭제 후 새 매물번호로 재등록된 매물 (RELISTED / RELISTED_PRICE_DOWN)
     * - 동일 동·평형·중층(비노출 층)이지만 서로 다른 세대인 복수 매물 분리 인식
     * 이 즉시 검증되도록 어제 스냅샷을 구성합니다.
     */
    fun generateInitialHistoricalSnapshots(
        complexNo: String,
        bundle: ComplexRemoteBundle
    ): Pair<List<DailySnapshotEntity>, List<ArticleSnapshotEntity>> {
        val today = LocalDate.now()
        val dailyList = mutableListOf<DailySnapshotEntity>()

        val baseDeals = bundle.articles.filter { it.tradeTypeCode == "A1" }
        val baseLeases = bundle.articles.filter { it.tradeTypeCode == "B1" }
        val baseRents = bundle.articles.filter { it.tradeTypeCode == "B2" }

        val baseDealCount = baseDeals.size
        val baseLeaseCount = baseLeases.size
        val baseRentCount = baseRents.size

        val baseDealMin = baseDeals.minOfOrNull { it.priceManwon } ?: 89500L
        val baseDealMax = baseDeals.maxOfOrNull { it.priceManwon } ?: 158000L
        val baseLeaseMin = baseLeases.minOfOrNull { it.priceManwon } ?: 50000L
        val baseLeaseMax = baseLeases.maxOfOrNull { it.priceManwon } ?: 85000L

        val dealOffsets = listOf(-4, -3, -3, -2, -2, -1, -1, 0, +1, +2, +1, 0, -1)
        val leaseOffsets = listOf(-2, -2, -1, -1, 0, 0, +1, +1, 0, -1, -1, 0, 0)
        val rentOffsets = listOf(-1, -1, 0, 0, 0, +1, +1, 0, 0, +1, 0, 0, 0)
        val minPriceOffsets = listOf(1500L, 1500L, 1000L, 1000L, 1000L, 500L, 500L, 500L, 0L, 0L, 500L, 500L, 500L)

        for (daysAgo in 13 downTo 1) {
            val idx = 13 - daysAgo
            val dateStr = today.minusDays(daysAgo.toLong()).toString()
            val dCount = (baseDealCount + dealOffsets[idx]).coerceAtLeast(1)
            val lCount = (baseLeaseCount + leaseOffsets[idx]).coerceAtLeast(1)
            val rCount = (baseRentCount + rentOffsets[idx]).coerceAtLeast(1)
            val pOffset = minPriceOffsets[idx]

            dailyList.add(
                DailySnapshotEntity(
                    complexNo = complexNo,
                    date = dateStr,
                    areaNo = "ALL",
                    areaName = "전체",
                    dealCount = dCount,
                    leaseCount = lCount,
                    rentCount = rCount,
                    dealMinPriceManwon = baseDealMin + pOffset,
                    dealMaxPriceManwon = baseDealMax,
                    dealAvgPriceManwon = ((baseDealMin + pOffset + baseDealMax) / 2),
                    leaseMinPriceManwon = baseLeaseMin + (pOffset / 2),
                    leaseMaxPriceManwon = baseLeaseMax,
                    leaseAvgPriceManwon = ((baseLeaseMin + baseLeaseMax) / 2),
                    rentMinDepositManwon = 10000L,
                    rentMinMonthlyManwon = 165L,
                    newArticleCount = if (daysAgo % 3 == 0) 2 else 1,
                    relistedArticleCount = if (daysAgo % 2 == 0) 1 else 2,
                    removedArticleCount = if (daysAgo % 4 == 0) 1 else 0,
                    priceChangedCount = if (daysAgo % 2 == 0) 1 else 0
                )
            )

            for (pyeong in bundle.overview.pyeongList) {
                val pyeongArticles = bundle.articles.filter { it.areaNo == pyeong.areaNo }
                val pDeals = pyeongArticles.filter { it.tradeTypeCode == "A1" }
                val pLeases = pyeongArticles.filter { it.tradeTypeCode == "B1" }
                val pRents = pyeongArticles.filter { it.tradeTypeCode == "B2" }

                val pDealMin = pDeals.minOfOrNull { it.priceManwon } ?: 0L
                val pDealMax = pDeals.maxOfOrNull { it.priceManwon } ?: 0L
                val pLeaseMin = pLeases.minOfOrNull { it.priceManwon } ?: 0L
                val pLeaseMax = pLeases.maxOfOrNull { it.priceManwon } ?: 0L

                dailyList.add(
                    DailySnapshotEntity(
                        complexNo = complexNo,
                        date = dateStr,
                        areaNo = pyeong.areaNo,
                        areaName = pyeong.areaName,
                        dealCount = (pDeals.size + (dealOffsets[idx] / 3)).coerceAtLeast(if (pDeals.isNotEmpty()) 1 else 0),
                        leaseCount = pLeases.size,
                        rentCount = pRents.size,
                        dealMinPriceManwon = if (pDealMin > 0) pDealMin + pOffset else 0L,
                        dealMaxPriceManwon = pDealMax,
                        dealAvgPriceManwon = if (pDeals.isNotEmpty()) pDeals.map { it.priceManwon }.average().roundToInt().toLong() else 0L,
                        leaseMinPriceManwon = pLeaseMin,
                        leaseMaxPriceManwon = pLeaseMax,
                        leaseAvgPriceManwon = if (pLeases.isNotEmpty()) pLeases.map { it.priceManwon }.average().roundToInt().toLong() else 0L,
                        rentMinDepositManwon = pRents.minOfOrNull { it.priceManwon } ?: 0L,
                        rentMinMonthlyManwon = pRents.minOfOrNull { it.rentPriceManwon } ?: 0L
                    )
                )
            }
        }

        val yesterdayStr = today.minusDays(1).toString()
        val yesterdayArticles = mutableListOf<ArticleSnapshotEntity>()

        bundle.articles.forEachIndexed { index, item ->
            // 1. 순수 신규 매물 시뮬레이션: 첫 번째 매물(261100101)과 108동 중층 두 번째 별도 매물(261100310)은 어제 없던 신규 매물로 설정
            if (index == 0 || item.articleNo == "261100310") return@forEachIndexed

            // 2. 삭제 후 재등록(Relisted) 시뮬레이션:
            // - 261100301 (107동 84A㎡ 24/35층 남향 12억3,500): 어제는 구 매물번호 #261088777 및 12억5,000이었으나 삭제 후 오늘 새 번호로 인하 재등록!
            // - 261100201 (105동 74㎡ 중/32층 남향 10억8,500): 비노출 '중층'이지만 동일 중개사·동일 설명으로 구 매물번호 #261077555 삭제 후 재등록!
            val yesterdayArticleNo = when (item.articleNo) {
                "261100301" -> "261088777"
                "261100201" -> "261077555"
                else -> item.articleNo
            }

            val yesterdayPrice = when (item.articleNo) {
                "261100301" -> item.priceManwon + 1500L // 삭제 후 1,500만 인하 재등록 (RELISTED_PRICE_DOWN)
                "261100201" -> item.priceManwon // 삭제 후 동일 호가 재등록 (RELISTED)
                "261100103" -> item.priceManwon + 1500L // 동일 번호 유지 1,500만 인하 (PRICE_DOWN)
                "261100202" -> item.priceManwon + 2000L // 동일 번호 유지 2,000만 인하 (PRICE_DOWN)
                "261100304" -> item.priceManwon - 1000L // 동일 번호 유지 1,000만 인상 (PRICE_UP)
                else -> item.priceManwon
            }

            yesterdayArticles.add(
                ArticleSnapshotEntity(
                    complexNo = complexNo,
                    date = yesterdayStr,
                    articleNo = yesterdayArticleNo,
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
                    dealOrWarrantPrc = PriceParser.formatManwon(yesterdayPrice),
                    priceManwon = yesterdayPrice,
                    rentPrc = item.rentPrc,
                    rentPriceManwon = item.rentPriceManwon,
                    articleConfirmYmd = item.articleConfirmYmd,
                    articleFeatureDesc = item.articleFeatureDesc,
                    tagListText = item.tagList.joinToString(","),
                    realtorName = item.realtorName,
                    sameAddrCnt = item.sameAddrCnt,
                    sameAddrMaxPrc = item.sameAddrMaxPrc,
                    sameAddrMinPrc = item.sameAddrMinPrc,
                    changeStatus = ArticleSnapshotEntity.CHANGE_UNCHANGED,
                    previousPriceManwon = yesterdayPrice,
                    priceDiffManwon = 0L
                )
            )
        }

        // 어제 있었으나 오늘 완전히 거래완료/노출종료된 매물 1건 추가
        yesterdayArticles.add(
            ArticleSnapshotEntity(
                complexNo = complexNo,
                date = yesterdayStr,
                articleNo = "261099999",
                articleName = bundle.overview.complexName,
                tradeTypeCode = "A1",
                tradeTypeName = "매매",
                areaNo = "4",
                areaName = "84A㎡",
                supplyArea = 112.60,
                exclusiveArea = 84.97,
                buildingName = "109동",
                floorInfo = "17/35",
                direction = "남향",
                dealOrWarrantPrc = "11억 8,000",
                priceManwon = 118000L,
                rentPrc = "",
                rentPriceManwon = 0L,
                articleConfirmYmd = yesterdayStr.replace("-", ""),
                articleFeatureDesc = "급매 거래진행중, 로얄동 남향 판상형",
                tagListText = "급매,역세권",
                realtorName = "구성플랫폼공인중개사사무소",
                sameAddrCnt = 1,
                changeStatus = ArticleSnapshotEntity.CHANGE_UNCHANGED,
                previousPriceManwon = 118000L,
                priceDiffManwon = 0L
            )
        )

        return Pair(dailyList, yesterdayArticles)
    }

    private fun createArticle(
        articleNo: String,
        articleName: String,
        tradeTypeCode: String,
        tradeTypeName: String,
        areaNo: String,
        areaName: String,
        supplyArea: Double,
        exclusiveArea: Double,
        buildingName: String,
        floorInfo: String,
        direction: String,
        priceManwon: Long,
        rentPriceManwon: Long,
        confirmYmd: String,
        featureDesc: String,
        tags: List<String>,
        realtor: String,
        sameAddrCnt: Int
    ): RemoteArticleItem {
        val dealText = PriceParser.formatManwon(priceManwon)
        val rentText = if (rentPriceManwon > 0) "${rentPriceManwon}" else ""
        return RemoteArticleItem(
            articleNo = articleNo,
            articleName = articleName,
            tradeTypeCode = tradeTypeCode,
            tradeTypeName = tradeTypeName,
            areaNo = areaNo,
            areaName = areaName,
            supplyArea = supplyArea,
            exclusiveArea = exclusiveArea,
            buildingName = buildingName,
            floorInfo = floorInfo,
            direction = direction,
            dealOrWarrantPrc = dealText,
            priceManwon = priceManwon,
            rentPrc = rentText,
            rentPriceManwon = rentPriceManwon,
            articleConfirmYmd = confirmYmd,
            articleFeatureDesc = featureDesc,
            tagList = tags,
            realtorName = realtor,
            sameAddrCnt = sameAddrCnt,
            sameAddrMaxPrc = dealText,
            sameAddrMinPrc = dealText
        )
    }
}
