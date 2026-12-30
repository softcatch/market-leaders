package io.github.softcatch.marketleaders.sector.application;

import io.github.softcatch.marketleaders.collector.application.FindTradingDates;
import io.github.softcatch.marketleaders.common.ApiException;
import io.github.softcatch.marketleaders.common.ErrorCode;
import io.github.softcatch.marketleaders.common.RequestValues;
import io.github.softcatch.marketleaders.sector.domain.SectorDetail;
import io.github.softcatch.marketleaders.sector.domain.SectorListStore;
import io.github.softcatch.marketleaders.sector.domain.SectorListStore.Point;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 산업군 하나의 상세와 그룹 지수를 찾는다. 읽는 사이에 전체 계산이 커밋돼도 섞이지 않게 한 시점의 데이터만 읽는다.
 * 번호와 날짜는 요청에서 받은 그대로 받는다. 없는 산업군을 날짜 오류보다 먼저 답해야 하기 때문이다.
 */
@Service
public class FindSectorDetail {

    /** 상세의 순위 변동은 항상 1개월 전과 비교한다. */
    private static final int RANK_CHANGE_DAYS = 21;

    private final FindTradingDates tradingDates;
    private final SectorListStore sectors;

    FindSectorDetail(FindTradingDates tradingDates, SectorListStore sectors) {
        this.tradingDates = tradingDates;
        this.sectors = sectors;
    }

    /** @param date 생략했으면 null */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DatedSector find(String id, String date, String market) {
        return find(sectorId(id), date, market);
    }

    /**
     * @param from 생략했으면 null이고 공개된 가장 오래된 날부터다
     * @param to   생략했으면 null. 상세의 date와 똑같이 해석하고, 산업군 값이 없을 때의 오류도 같다
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SectorSeries series(String id, String market, String benchmark, String from, String to) {
        long sectorId = sectorId(id);
        LocalDate first = from == null ? LocalDate.EPOCH : RequestValues.date(from);
        LocalDate asOf = find(sectorId, to, market).asOf();
        return new SectorSeries(asOf, sectors.findPoints(sectorId, market, benchmark, first, asOf));
    }

    private long sectorId(String id) {
        Long found = sectors.findId(id);
        if (found == null) {
            throw new ApiException(ErrorCode.SECTOR_001);
        }
        return found;
    }

    private DatedSector find(long id, String date, String market) {
        LocalDate asOf = tradingDates.resolve(date);
        SectorDetail sector = sectors.findDetail(id, asOf, market, RANK_CHANGE_DAYS);
        if (sector == null) {
            throw new ApiException(ErrorCode.DATE_002);
        }
        return new DatedSector(asOf, sector);
    }

    public record DatedSector(LocalDate asOf, SectorDetail sector) {
    }

    public record SectorSeries(LocalDate asOf, List<Point> points) {
    }
}
